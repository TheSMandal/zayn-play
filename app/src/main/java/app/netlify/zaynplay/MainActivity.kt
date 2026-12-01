@file:OptIn(InternalAPI::class)
package app.netlify.zaynplay
import com.lagradost.cloudstream3.InternalAPI

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.view.ActionMode
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.netlify.zaynplay.engine.EngineApp
import app.netlify.zaynplay.engine.EngineLogger
import app.netlify.zaynplay.engine.EngineStore
import app.netlify.zaynplay.engine.ZaynCrashHandler
import app.netlify.zaynplay.engine.ZaynLogRedactor
import app.netlify.zaynplay.engine.ZaynBackupScheduler
import app.netlify.zaynplay.engine.ZaynDownloads
import app.netlify.zaynplay.engine.ZaynEngine
import app.netlify.zaynplay.engine.ZaynPrefsStore
import app.netlify.zaynplay.engine.ZaynPlayer
import app.netlify.zaynplay.ui.home.HomeNav
import app.netlify.zaynplay.ui.home.HomeUiHost
import app.netlify.zaynplay.ui.home.HomeViewModel
import app.netlify.zaynplay.ui.browse.BrowseDestination
import app.netlify.zaynplay.ui.browse.BrowseNav
import app.netlify.zaynplay.ui.browse.BrowseUiHost
import app.netlify.zaynplay.ui.browse.BrowseViewModel
import app.netlify.zaynplay.ui.browse.HealedTitlesBridge
import app.netlify.zaynplay.ui.account.AccountDestination
import app.netlify.zaynplay.ui.account.AccountNav
import app.netlify.zaynplay.ui.account.AccountUiHost
import app.netlify.zaynplay.ui.account.AccountViewModel
import app.netlify.zaynplay.ui.providers.ProvidersDestination
import app.netlify.zaynplay.ui.providers.ProvidersNav
import app.netlify.zaynplay.ui.providers.ProvidersUiHost
import app.netlify.zaynplay.ui.providers.ProvidersViewModel
import app.netlify.zaynplay.ui.player.PlayerEngine
import app.netlify.zaynplay.ui.player.PlayerUiHost
import app.netlify.zaynplay.ui.player.PlayerViewModel
import app.netlify.zaynplay.ui.player.ZaynPictureInPictureManager
import com.lagradost.api.setContext
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.network.initClient
import com.lagradost.cloudstream3.plugins.PluginManager
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Zayn Play (v1.0.3).
 *
 * The app shows the approved preview (assets/zaynplay-app.html),
 * shown in a single WebView. Phase B of the engine phase ports the
 * CloudStream engine core (vendored, decoupled — see
 * app/netlify/zaynplay/engine/ZaynEngine.kt): the "ZaynEngineNative"
 * bridge now implements E1–E11 + E26–E28 (repos, providers, home feed,
 * search, details, settings, update check). Player / downloads /
 * accounts / updater are still engine_not_ready (Phase C). No
 * CloudStream UI anywhere — the page is the approved preview only.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    // (Phase 1 native Home) Compose Home host + state. The flag is read
    // once in onCreate (useComposeHome); the ViewModel exists only when
    // the flag is on. composeDetourActive tracks a Compose → WebView
    // navigation (details/search/player/...); the page calls
    // onWebViewHome() on go('home'), which restores Compose Home.
    private lateinit var composeHomeView: ComposeView
    private var homeViewModel: HomeViewModel? = null
    // (Phase 2 native Browse) Compose Browse host + state. Same pattern as
    // Home: the flag is read once in onCreate (useComposeBrowse); the
    // ViewModel exists only when the flag is on. composeBrowseDetourActive
    // tracks a Browse → WebView navigation (player/settings); the page
    // calls onWebViewBrowse() on go('search'|'psearch'|'list'|'details'|
    // 'library'), which restores Compose Browse.
    private lateinit var composeBrowseView: ComposeView
    private var browseViewModel: BrowseViewModel? = null
    // (Phase 3 native Account & Settings) Compose Account host + state.
    // Same pattern as Home/Browse: the flag is read once in onCreate
    // (useComposeAccountSettings); the ViewModel exists only when the
    // flag is on. composeAccountDetourActive tracks an Account -> WebView
    // navigation (player / Providers page); the page calls
    // onWebViewAccount() on go('settings'|'downloads'), which restores
    // Compose Account.
    private lateinit var composeAccountView: ComposeView
    private var accountViewModel: AccountViewModel? = null
    private var composeAccountSettingsEnabled = false
    private var composeAccountDetourActive = false
    private var lastAccountBackPress = 0L
    // (Phase 5A native boot login) True while the native Compose Login is
    // the boot entry point for a signed-out user (fresh install, sign-out,
    // session expiry). While true, Back on the Login root double-backs to
    // exit — it must never take a signed-out user Home. Persisted across
    // recreation like the other Compose detour flags; cleared on sign-in
    // (showComposeHomeFromAccount) and by AccountViewModel.goHome().
    private var bootLoginActive = false
    // (Phase 4 native Providers) Compose Providers host + state. Same
    // pattern as Home/Browse/Account: the flag is read once in onCreate
    // (useComposeProviders); the ViewModel exists only when the flag is
    // on. composeProvidersDetourActive tracks a Providers -> WebView
    // navigation (Home / Settings when those flags are off); the page
    // calls onWebViewProviders() from ZP_openSettings('g-provider'),
    // which restores Compose Providers.
    private lateinit var composeProvidersView: ComposeView
    private var providersViewModel: ProvidersViewModel? = null
    private var composeProvidersEnabled = false
    private var composeProvidersDetourActive = false
    private var lastProvidersBackPress = 0L
    // (Phase 5B native Player Controls) Compose Player host + state. Same
    // pattern as Providers: the flag is read once in onCreate
    // (useComposePlayer); the ViewModel exists only when the flag is on.
    // The ComposeView stays GONE until onPlayerStageRect reports the
    // stage visible; the TextureView still renders the video behind the
    // page's transparent hole. Flag OFF = the WebView controls exactly
    // as today (no CSS injection, no event routing).
    private lateinit var composePlayerView: ComposeView
    private var playerViewModel: PlayerViewModel? = null
    private var composePlayerEnabled = false
    private var playerPipManager: ZaynPictureInPictureManager? = null
    private var nativePlayerCssInjected = false
    private var composeBrowseEnabled = false
    private var composeBrowseDetourActive = false
    private var lastBrowseBackPress = 0L
    private var composeHomeEnabled = false
    private var composeDetourActive = false
    /** D2: native double-back timestamp for Compose Home (JS goBack's "বের হতে আবার Back চাপুন" twin). */
    private var lastComposeBackPress = 0L

    // (audit P2 #43 / W1-2) Native double-back timestamp for the
    // pre-JS window: Back before the page defines ZaynApp must toast
    // "press again to exit" like every other root, not finish at once.
    private var lastEarlyBackPress = 0L

    // (audit P2 #46d / W7-12) Last theme mode pushed into the page,
    // so onResume skips the re-persist when the mode is unchanged.
    // Reset on every page load start (a fresh page has applied
    // nothing yet) — see onPageStarted.
    private var lastPushedThemeMode: String? = null

    // Engine bridge (phase B): the store behind settingsGet/settingsSet,
    // the real dispatcher (ZaynEngine), an IO coroutine scope for bridge
    // work, and the in-flight calls by id.
    private lateinit var engineStore: EngineStore
    private lateinit var zaynEngine: ZaynEngine
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engineJobs = ConcurrentHashMap<String, Job>()

    // (v1.0.22 C ITEM 8) System-volume observer: watches Settings.System
    // for STREAM_MUSIC changes (hardware buttons / system UI) so the
    // player UI follows the system volume both ways.
    private var systemVolumeObserver: ContentObserver? = null
    private var lastSystemVolumeFrac = -1f

    // (v1.0.20 P20-B5) Queued engine events: pushEngineEvent used to
    // evaluateJavascript("window.__zaynEvent && ...") with no queue —
    // if the page's JS had not defined __zaynEvent yet, the event was
    // silently dropped. The pluginsChanged{ready:true} boot trigger is
    // the only 'boot' update-check caller, so one dropped event meant
    // no update check that day. Events now queue until the page is
    // ready (onPageFinished, or a readiness probe), then flush in
    // order. Queue is capped (oldest non-pluginsChanged dropped first).
    private val pendingEngineEvents = ArrayDeque<Pair<String, JSONObject>>()
    private var pageJsReady = false

    // Phase C player (P0 overlay, engine-design.md §5.5/§7.2): a
    // chrome-less TextureView ExoPlayer renders into, positioned over the
    // WebView's player stage from the rect the page reports. No native
    // controls — every control stays HTML.
    //
    // TextureView (not SurfaceView) is deliberate: a SurfaceView lives on
    // its own layer — behind the window it would be hidden by the
    // WebView, above it (ZOrderOnTop/MediaOverlay) it would cover the
    // HTML controls inside the stage. A TextureView composites as a
    // normal View BELOW the WebView, so the HTML controls draw above the
    // video and stay tappable; the page punches a transparent hole in
    // the stage (body / #scr-player / .stage-video backgrounds off,
    // poster hidden) while the surface is visible, and the WebView
    // background is set transparent for the same window.
    private lateinit var playerSurface: TextureView
    private lateinit var zaynPlayer: ZaynPlayer
    // (v1.0.10 L1) Frame-arrival probe state: see startFrameProbe().
    private var frameProbeRunning = false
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
    private var lastStageRect: JSONObject? = null
    // (v1.0.5 A1/A4) Last KNOWN-GOOD stage rect (visible=true, non-degenerate):
    // the native side re-applies this on config change / playerState instead
    // of trusting one possibly-false page report for the rest of the session.
    private var lastGoodStageRect: JSONObject? = null
    // (v1.0.5 A1) The WebView background colour actually in effect (there is
    // no getter) — logged with every playerStage report.
    private var lastWebViewBgColor: Int = Color.TRANSPARENT

    // True while the player is fullscreen: the immersive hide must be
    // re-applied after every rotation / focus change / resume, because the
    // window re-layout on configuration change drops the hidden bars.
    private var isPlayerFullscreen = false
    // (v1.0.18 P16-04) Restore-file picker: the WebView file input
    // (backup restore) has no DownloadListener/file chooser without
    // onShowFileChooser + an ActivityResultLauncher.
    private var fileChooserCallback: ValueCallback<Array<android.net.Uri>>? = null
    private lateinit var fileChooserLauncher: ActivityResultLauncher<String>
    private lateinit var restoreFileLauncher: ActivityResultLauncher<String>
    private lateinit var profilePhotoLauncher: ActivityResultLauncher<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        // (v1.0.20 P21-B4) Cold-start anchor: first-feed paint (JS
        // perfFirstPaint bridge call) measures against this.
        EngineLogger.coldStartT0Ms = SystemClock.elapsedRealtime()
        // (v1.0.28 item 8) Fatal-only crash handler (also installed
        // from SplashActivity; idempotent).
        ZaynCrashHandler.install(this)
        // FIX 5: follow the STORED app theme choice (System/Dark/Light);
        // FOLLOW_SYSTEM only when nothing is stored yet. The WebView's
        // prefers-color-scheme then matches the app theme, and the in-app
        // theme setting switches the UI live.
        ThemePrefs.applyStoredNightMode(this)
        super.onCreate(savedInstanceState)
        // (v1.0.18 P16-04) Register before the WebView can open a file
        // input (registerForActivityResult must run before STARTED).
        fileChooserLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            fileChooserCallback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
            fileChooserCallback = null
        }
        // (Phase 3 native Account & Settings) Restore file picker + profile
        // photo picker for the Compose Account screens (same
        // register-before-STARTED rule as the WebView file chooser).
        restoreFileLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri == null) return@registerForActivityResult
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: ""
                accountViewModel?.restoreFromJson(text)
            } catch (e: Exception) {
                accountViewModel?.toast("Could not read the backup file")
            }
        }
        profilePhotoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            // (Phase 5A) A cancelled picker must not leave the signup
            // photo request armed — the next Profile pick would be
            // misrouted into the signup staging slot.
            if (uri == null) {
                accountViewModel?.awaitingSignupPhoto = false
                return@registerForActivityResult
            }
            val dataUrl = downscaleProfilePhoto(uri)
            if (dataUrl == null) {
                accountViewModel?.awaitingSignupPhoto = false
                accountViewModel?.toast("Could not read that photo")
                return@registerForActivityResult
            }
            // (Phase 5A) Signup photo: stage it in the login state — do
            // NOT persist yet (it is persisted locally-only at OTP
            // verify, never sent to the server).
            if (accountViewModel?.awaitingSignupPhoto == true) {
                accountViewModel?.setSignupPhoto(dataUrl)
                return@registerForActivityResult
            }
            val name = accountViewModel?.settingString("profileName", "Zayn") ?: "Zayn"
            accountViewModel?.saveProfile(name, dataUrl, removePhoto = false)
        }
        // Edge-to-edge for the whole app (v0.1.5): the page lays out behind
        // the status bar on every screen — content starts at the very top
        // edge and the status icons float over it. The theme already makes
        // the status bar transparent and the nav bar app_bg; this only stops
        // the system from pushing the WebView below the status bar. (The
        // player still hides the bars entirely via setImmersiveMode.)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        // Fullscreen video must reach every edge, including the punch-hole
        // camera cutout (v0.1.6): Android's default cutout mode insets the
        // window on the cutout edge in landscape — a black strip on the
        // left where the camera sits — even though the page itself lays out
        // full-bleed (the WebView is match_parent and the player stage was
        // measured at 0,0,2400,1080 in headless Chrome). SHORT_EDGES lets
        // the window draw into the cutout on the short edges, so the video
        // covers the whole screen; the camera dot itself simply covers a
        // few pixels of video, as in every fullscreen video app.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attrs = window.attributes
            attrs.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attrs
        }
        applyStatusBarIconAppearance()
        // (v2.1.14) Phone stays fixed portrait; tablet follows the sensor
        // through all four orientations; TV stays fixed landscape.
        // The page gets the same form factor (?form=...) so it can switch
        // to the tablet / TV layout.
        val form = formFactor()
        requestedOrientation = formOrientation(form)
        // (Phase 1 native Home) Read the flag here, before setContentView
        // (same read-before-store pattern as formFactor()/layout); it is
        // only *applied* after zaynEngine exists, below.
        composeHomeEnabled = useComposeHome()
        composeBrowseEnabled = useComposeBrowse()
        composeAccountSettingsEnabled = useComposeAccountSettings()
        composeProvidersEnabled = useComposeProviders()
        composePlayerEnabled = useComposePlayer()
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webview)
        setWebViewBackground(currentBackgroundColor())
        // (combined fix) The nav-bar colour comes only from the theme,
        // applied once at window creation, and nothing ever repaints it —
        // a light nav bar survived a flip to dark (#F2F3F7 strip). Paint
        // it from the same resolved night/day colour as the WebView bg.
        window.navigationBarColor = currentBackgroundColor()
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        // (v1.0.25 E) Long-press text selection OFF (native backstop; the
        // primary layer is the global CSS user-select:none rule in
        // zaynplay-app.html). Consuming the View long-click stops the
        // WebView's built-in long-press -> selection path. Touch/pointer
        // dispatch to JS is untouched, so the pointerdown-timer holds
        // (provider pin, volume hold, hold-2x) and the long-press menus
        // keep firing. If this ever proved to swallow a JS hold on the
        // phone, delete this one line — the CSS layer still covers
        // display text on its own.
        webView.setOnLongClickListener { true }
        webView.webViewClient = object : WebViewClient() {
            // (audit P1 #30 / W7-7 + P2 #46a + P2 #46d) A new page is
            // loading: the old page's JS is gone, so queued engine
            // events must WAIT for the new page's __zaynEvent instead
            // of flushing into a page without it and being dropped
            // (pageJsReady stayed true across ReloadApp — there was no
            // "= false" anywhere). The stale read-reply cache is
            // cleared for the same reason (JS _seq restarts at 0), and
            // the last-pushed theme is forgotten so the next resume
            // push re-applies it to the fresh page.
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                pageJsReady = false
                lastPushedThemeMode = null
                if (::zaynEngine.isInitialized) zaynEngine.clearReadDedup()
            }

            // (v1.0.20 P20-B5) The page's scripts have run by now, so
            // window.__zaynEvent exists — flush any engine events queued
            // while the page was still loading.
            override fun onPageFinished(view: WebView?, url: String?) {
                pageJsReady = true
                flushPendingEngineEvents()
                // (Phase 1 native Home) The page's JS has booted: re-read
                // providers (first-sight default-ON flips may have landed)
                // and adopt the saved provider (localStorage zayn-provider)
                // so Compose and WebView agree on the current tab.
                if (composeHomeEnabled) {
                    homeViewModel?.onPageReady()
                }
                if (composeHomeEnabled || composeBrowseEnabled) {
                    readSavedProvider()
                }
            }

            // Sample links inside the UI (provider sites, repo pages) open
            // in the browser; the app UI itself stays in the WebView.
            // The zaynplay://auth redirect is the OAuth capture path
            // (design §5.8 Accounts): it stays in-app and is handed to
            // the bridge as an authRedirect event.
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val url = request?.url ?: return false
                if (url.scheme == "zaynplay" && url.host == "auth") {
                    val provider = url.getQueryParameter("provider") ?: ""
                    val code = url.getQueryParameter("code") ?: ""
                    pushEngineEvent(
                        "authRedirect",
                        JSONObject()
                            .put("provider", provider)
                            .put("redirectUrl", url.toString())
                            .put("code", code),
                    )
                    EngineLogger.log("accounts", "auth redirect captured for $provider")
                    return true
                }
                if (url.scheme == "http" || url.scheme == "https") {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.toString())))
                    return true
                }
                // (v2.1.1) About's Email row uses a mailto: link — without
                // this the WebView tries to load it and shows an error
                // page. Hand it to the mail app like http(s) links.
                if (url.scheme == "mailto") {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.toString())))
                    return true
                }
                return false
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage?): Boolean {
                message?.let { Log.d("ZaynPlay", "${it.sourceId()}:${it.lineNumber()} ${it.message()}") }
                return true
            }

            // (v1.0.18 P16-04) Without this, the backup-restore file
            // input does nothing when tapped (no chooser ever opens).
            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<android.net.Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                return try {
                    fileChooserLauncher.launch("*/*")
                    true
                } catch (e: Exception) {
                    fileChooserCallback = null
                    false
                }
            }
        }

        // True fullscreen for the player: the page rotates the activity to
        // real landscape via setOrientationLandscape and hides the Android
        // status/nav bars through setFullscreen here, so the video covers
        // the whole screen. (Named ZaynAppNative — the page already defines
        // its own window.ZaynApp object for back navigation.)
        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun setFullscreen(on: Boolean) {
                runOnUiThread {
                    isPlayerFullscreen = on
                    setImmersiveMode(on)
                }
            }

            // (Phase 1 native Home) The page calls this from go('home') so
            // the activity knows the WebView is back at Home and can
            // restore Compose Home after a detour (details/search/player).
            // Runs on the JS bridge thread — hop to main. No-op unless the
            // flag is on and a detour is active, so WebView mode is
            // untouched.
            @JavascriptInterface
            fun onWebViewHome() {
                runOnUiThread { restoreComposeHome() }
            }

            // (Phase 2 native Browse) The page calls this from go() for
            // search|psearch|list|details|library so the activity knows
            // the WebView is back on a Browse screen and can restore
            // Compose Browse after a detour (player/settings). No-op
            // unless the flag is on and a Browse detour is active, so
            // WebView mode is untouched.
            @JavascriptInterface
            fun onWebViewBrowse(route: String) {
                runOnUiThread { restoreComposeBrowse(route) }
            }

            // (Phase 3 native Account & Settings) NEW dedicated hook
            // (coordinator decision D2): the page calls this from go()
            // for settings|downloads so the activity knows the WebView is
            // back on an Account screen and can restore Compose Account
            // after a detour (player / Providers page). onWebViewBrowse
            // was NOT extended. Guarded in the HTML; no-op unless the
            // flag is on and an Account detour is active.
            @JavascriptInterface
            fun onWebViewAccount(route: String) {
                runOnUiThread { restoreComposeAccount(route) }
            }

            // (Phase 4 native Providers) NEW dedicated hook: the page
            // calls this from ZP_openSettings('g-provider') so the
            // activity knows the WebView opened the Providers page and
            // can restore Compose Providers after a detour (Home /
            // Settings when those flags are off). It is NOT called from
            // go() — a plain go('settings') cannot tell the hub from the
            // Providers sub-page, and ZP_openSettings is the one caller
            // that knows. Guarded in the HTML; no-op unless the flag is
            // on and a Providers detour is active.
            @JavascriptInterface
            fun onWebViewProviders() {
                runOnUiThread { restoreComposeProviders() }
            }

            // (Phase 5A native boot login) The WebView calls this from
            // zpShowLoginPage() (sign-out / session-expired / signed-out
            // boot) so a signed-out user lands on the native Compose
            // Welcome/Login instead of the deleted WebView auth overlay.
            // It only shows the login screen — no preferences are cleared
            // here (sign-out / expiry already cleared the session).
            @JavascriptInterface
            fun showNativeLogin() {
                runOnUiThread { this@MainActivity.showNativeLogin() }
            }

            // (audit P2 #43 / W1-4) Hide-login path for a late
            // signed-in verdict: the page's 3 s boot fallback can show
            // the native login to a signed-in user when the JS
            // signed-in hint is gone AND cloudStatus is slow. When
            // cloudStatus later lands signed-in, the page calls this
            // (instead of forcing an OTP re-sign-in) and the login is
            // dismissed back to Home. Gated on the NATIVE token: a
            // signed-out user (or a user mid-OTP with no valid token)
            // is never yanked out of the login, and it only acts while
            // the boot login is the thing showing. Contract for the
            // JS side: call only from the boot-fallback recovery path,
            // once, when cloudStatus lands signed-in after the
            // fallback login was shown.
            @JavascriptInterface
            fun dismissBootLoginIfSignedIn() {
                runOnUiThread {
                    if (!bootLoginActive) return@runOnUiThread
                    val signedIn = try { zaynEngine.cloudSignedIn() } catch (e: Exception) { false }
                    if (signedIn) showComposeHomeFromAccount()
                }
            }

            @JavascriptInterface
            fun setOrientationLandscape(on: Boolean) {
                runOnUiThread {
                    // Exiting fullscreen restores the form-appropriate
                    // orientation (v0.1.5): portrait on a phone, landscape
                    // on a tablet / TV — the old unconditional PORTRAIT
                    // forced the whole app portrait on tablet/TV. Uses
                    // the same formFactor() detection as onCreate, so
                    // phone behaviour is unchanged.
                    // (v2.1.13 F) While playing, SENSOR_LANDSCAPE — NOT fixed
                    // LANDSCAPE: fixed landscape locks to ONE landscape
                    // direction, so a 180° flip to reverse landscape never
                    // rotated the player. Sensor landscape follows the
                    // device between landscape and reverse-landscape even
                    // when the system auto-rotate setting is OFF (the sensor
                    // is read directly, not the setting) — and it can NEVER
                    // produce portrait: only the two landscape directions
                    // are in its allowed set. The exit path below restores
                    // the form orientation (v2.1.14: tablet → sensor, all
                    // four directions — a portrait tablet stays portrait
                    // after leaving the player).
                    requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        else formOrientation(formFactor())
                    // (v1.0.5 A1/A5) Log what was requested AND what the
                    // configuration actually is — V1.0.4 proved the
                    // landscape request did not take effect on Samim's
                    // vivo (portrait screenshot with .fs applied) and the
                    // log could not say why. If the ROM ignores the
                    // request, re-assert sensor landscape after 600 ms
                    // (v2.1.13 F: the primary request is already
                    // SENSOR_LANDSCAPE, so this only repeats it) and log
                    // the outcome either way.
                    EngineLogger.log(
                        "player",
                        "orientation landscape=$on requestedOrientation=$requestedOrientation " +
                            "configOrientation=${resources.configuration.orientation}",
                    )
                    if (on) {
                        window.decorView.postDelayed({
                            if (isPlayerFullscreen &&
                                resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
                            ) {
                                EngineLogger.log(
                                    "player",
                                    "orientation fallback: still portrait 600ms after LANDSCAPE request, " +
                                        "trying SENSOR_LANDSCAPE",
                                )
                                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            } else {
                                EngineLogger.log(
                                    "player",
                                    "orientation check: configOrientation=${resources.configuration.orientation} " +
                                        "after LANDSCAPE request",
                                )
                            }
                        }, 600)
                    }
                }
            }

            @JavascriptInterface
            fun setThemePref(pref: String) {
                // FIX 5: the WebView pushes every theme change here
                // (System/Dark/Light) so the next cold start's splash
                // follows the app's theme, not just the system setting.
                // Stored for SplashActivity/MainActivity to read; applied
                // live too so the running activity's native chrome
                // (nav bar, WebView background) follows at once — no
                // recreation: MainActivity handles uiMode config changes.
                if (pref == "system" || pref == "dark" || pref == "light") {
                    ThemePrefs.store(this@MainActivity, pref)
                    runOnUiThread {
                        AppCompatDelegate.setDefaultNightMode(ThemePrefs.modeFor(pref))
                        // (combined fix) Repaint the nav bar with the
                        // just-applied night mode (see onCreate note) and
                        // push the new theme into the WebView — it never
                        // hears about a native-side change otherwise.
                        window.navigationBarColor = currentBackgroundColor()
                        pushThemeToWebView()
                    }
                }
            }

            @JavascriptInterface
            fun reloadApp() {
                // (v1.0.18 P17-13) The layout pick (phone/tablet/tv) only
                // takes effect on a fresh load: reload() would keep the
                // old ?form= query, so re-load with the current form.
                // (v1.0.21) A layout pick must also switch ORIENTATION:
                // a Tablet (or TV) pick on a phone forces landscape,
                // a Phone pick forces portrait — the same rule onCreate
                // applies (v2.1.14: a tablet pick follows the sensor
                // through all four orientations). Without this the page
                // would reload into the tablet CSS while the Activity
                // stayed portrait.
                // configChanges includes orientation, so this rotates
                // the existing activity instead of recreating it.
                runOnUiThread {
                    val form = formFactor()
                    requestedOrientation = formOrientation(form)
                    webView.loadUrl("file:///android_asset/zaynplay-app.html?bootsplash=0&form=$form")
                }
            }

            @JavascriptInterface
            fun openBatterySettings() {
                // (v1.0.18 P17-21) The Battery row used to toast and do
                // nothing. This opens the system Battery-optimization
                // list, where the user finds Zayn Play and sets
                // "Don't optimize".
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (e: Exception) {
                    EngineLogger.log("settings", "openBatterySettings failed: ${ZaynLogRedactor.redactText(e.message)}")
                }
            }

            @JavascriptInterface
            fun exitApp() {
                // (v1.0.18 P17-09) Confirm-exit: the in-app confirm sheet
                // (zpConfirm) cannot return a value to the synchronous
                // back-press path, so a confirmed exit finishes here.
                runOnUiThread { finish() }
            }

            @JavascriptInterface
            fun setStatusBarDarkIcons(dark: Boolean) {
                runOnUiThread {
                    WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = dark
                }
            }

            @JavascriptInterface
            fun setWindowBrightness(value: Float) {
                // Phase C: the brightness gesture drives the activity
                // window brightness while the player is open (a native
                // video surface has no per-view filter). -1 restores the
                // system brightness. The page calls this only while the
                // player screen is open; exitPlayerCleanup restores -1.
                runOnUiThread {
                    val attrs = window.attributes
                    attrs.screenBrightness = if (value < 0) {
                        WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    } else {
                        value.coerceIn(0.01f, 1.0f)
                    }
                    window.attributes = attrs
                }
            }

            @JavascriptInterface
            fun getSystemBrightness(): Float {
                // (v1.0.22 C ITEM 7) The player brightness state must
                // reflect the SYSTEM value: the window override in force,
                // else the system setting (0..255). -1 when unreadable
                // (the page keeps its own value).
                return try {
                    val win = window.attributes.screenBrightness
                    if (win >= 0f) win.coerceIn(0f, 1f)
                    else {
                        val sys = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
                        if (sys < 0) -1f else (sys / 255f).coerceIn(0f, 1f)
                    }
                } catch (e: Exception) {
                    -1f
                }
            }

            @JavascriptInterface
            fun getSystemVolume(): Float {
                // (v1.0.22 C ITEM 8) STREAM_MUSIC as the source of truth,
                // 0..1. -1 when unreadable (the page keeps its own value).
                return try {
                    val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return -1f
                    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
                } catch (e: Exception) {
                    -1f
                }
            }
        }, "ZaynAppNative")

        // Engine bridge (phase B, engine-design.md §4.2): a second
        // interface, "ZaynEngineNative", with one async entry point. call()
        // arrives on a WebView thread and returns at once — the work runs on
        // the IO coroutine scope and the reply is posted to the main thread,
        // which is the only thread allowed to call evaluateJavascript. The
        // existing "ZaynAppNative" 4 methods above are untouched.
        // Engine init: the DataStore-backed EngineApp shim, the NiceHttp
        // client (Conscrypt + 50 MB cache + DNS from settings), the
        // api-level context for WebViewResolver, then the initial plugin
        // load (online + local .cs3) — engineReady means that load was
        // attempted, even if it failed.
        engineStore = EngineStore(this)
        EngineApp.init(this, engineStore)
        // (v0.2.6) Host-compat: plugins read the live activity via
        // CommonActivity.INSTANCE.getActivity() (e.g. Cloudflare
        // dialogs, donation prompts). Point it at this activity.
        CommonActivity.setActivityInstance(this)
        // (v1.0.22 D ITEM 9) Donation-fragment backstop: every
        // plugin donation manager (CNC / Phisher / Raghav, dex-
        // verified 2026-11-28) shows its modal as a DialogFragment
        // via the stored Activity's FragmentManager. The v1.0.21
        // stack gate blocks getActivity() callers whose class name
        // contains "donat", but CNC managers never call it — they
        // store the Activity via setActivity() at plugin load()
        // (the loadPlugin ClassCastException retry hands them the
        // real Activity), so the gate cannot see them. Dismissing
        // on attach closes that hole generically, on every path
        // (repo install, home feed), for any manager
        // version, without touching plugin code or blocking
        // legitimate providers: the match is on the fragment class
        // name only, and only fragments whose name contains
        // "donat" are touched. dismissAllowingStateLoss() in
        // onFragmentAttached removes the fragment before its
        // dialog is ever created, so it never becomes visible.
        supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentAttached(fm: FragmentManager, f: Fragment, context: Context) {
                    if (!f.javaClass.name.contains("donat", ignoreCase = true)) return
                    EngineLogger.log("donation", "suppressing donation fragment ${f.javaClass.name}")
                    try {
                        if (f is DialogFragment) {
                            f.dismissAllowingStateLoss()
                        } else {
                            fm.beginTransaction().remove(f).commitAllowingStateLoss()
                        }
                    } catch (_: Exception) {
                    }
                }
            },
            false,
        )
        app.initClient(this)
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
        // (repo-fix-2 stale frame) It is ALSO a page event now: forwarded
        // to __zaynEvent so the page can hide its loading screen on the
        // real first frame instead of the play reply. NOTE: the page has
        // no playerFirstFrame handler yet (verified 2026-12-01) — until
        // JS adds the case, the forwarded event is a no-op in the page;
        // the surface gate above already fixes the visible stale frame.
        val playerEventCallback: (String, JSONObject) -> Unit = { type, data ->
            // (Phase 5B native Player) Route engine player events to the
            // native Compose player when it is mounted. Posted to the UI
            // thread: Compose state must only mutate on the main thread,
            // and the player callback may arrive on a player thread.
            runOnUiThread { playerViewModel?.onEngineEvent(type, data) }
            if (type == "playerFirstFrame") {
                // (v1.0.20 P21-B3) First-frame timing: the engine logs
                // request -> first frame for the current play session.
                if (::zaynEngine.isInitialized) zaynEngine.noteFirstFrame()
                runOnUiThread {
                    if (::webView.isInitialized) {
                        webView.evaluateJavascript(
                            "window.__zaynReportStage && window.__zaynReportStage()",
                            null,
                        )
                    }
                }
                pushEngineEvent("playerFirstFrame", data)
            } else {
                if (type == "playerState") reassertVideoHole()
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
        zaynEngine = ZaynEngine(this, engineStore, zaynPlayer, zaynDownloads, engineScope, { type, data -> pushEngineEvent(type, data) }, { rect ->
            onPlayerStageRect(rect)
        }, clearWebViewCache = {
            // (v1.0.18 P16-06) WebView.clearCache must run on the UI
            // thread; the engine invokes this from cacheClear.
            runOnUiThread { webView.clearCache(true) }
        })
        // (v1.0.18 P17-20) (Re-)schedule the auto-backup once per
        // launch from the stored backupFreq/backupFolder.
        ZaynBackupScheduler.schedule(this)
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
            zaynEngine.migrateRepoIdentity()
            // (v1.0.14 P5-9) Track whether the initial plugin load threw:
            // before this, markReady() + pluginsChanged{ready:true} fired
            // unconditionally after swallowed exceptions, so the page
            // believed plugins were ready when they were not.
            var pluginLoadError: String? = null
            try {
                PluginManager.___DO_NOT_CALL_FROM_A_PLUGIN_loadAllOnlinePlugins(this@MainActivity)
                PluginManager.___DO_NOT_CALL_FROM_A_PLUGIN_loadAllLocalPlugins(this@MainActivity, false)
            } catch (e: Exception) {
                pluginLoadError = "${e.javaClass.simpleName}: ${e.message}"
                EngineLogger.log("engine", "initial plugin load threw ${ZaynLogRedactor.redactText(e.message)}")
            }
            // (v0.2.1-g) APIHolder.initAll() was never called: apply
            // MainAPI.init() / clone-site overrides to every loaded API.
            // (loadPlugin also calls it per plugin; this covers the bulk
            // load path end-to-end.)
            try {
                com.lagradost.cloudstream3.APIHolder.initAll()
            } catch (e: Exception) {
                if (pluginLoadError == null) pluginLoadError = "${e.javaClass.simpleName}: ${e.message}"
                EngineLogger.log("engine", "APIHolder.initAll threw ${ZaynLogRedactor.redactText(e.message)}")
            }
            if (pluginLoadError != null) {
                pushEngineEvent("pluginsChanged", JSONObject().put("ready", false).put("error", pluginLoadError))
            } else {
                zaynEngine.markReady()
                pushEngineEvent("pluginsChanged", JSONObject().put("ready", true))
            }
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
        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun call(id: String, method: String, json: String) {
                val job = engineScope.launch {
                    val params = try {
                        JSONObject(json)
                    } catch (e: Exception) {
                        engineReply(id, engineError("invalid_input", "Bad request"))
                        return@launch
                    }
                    // (v1.0.14 P4/F4) Feed-lifecycle logging: name the
                    // provider for homeFeed so the log shows WHICH feed is
                    // loading. Only the providerName field is read — never
                    // the full params JSON (it can carry tokens/URLs).
                    val _prov = if (method == "homeFeed") " provider=${params.optString("providerName", "?")}" else ""
                    EngineLogger.log("bridge", "$method id=$id$_prov")
                    // (v1.0.2) The native side must ALWAYS reply. A native
                    // timeout used to cancel this coroutine (homeFeed
                    // rethrows CancellationException) and skip engineReply,
                    // so JS heard nothing until its own 150 s timer — the
                    // Home skeleton spun with no error for up to 150 s.
                    // (v1.0.22 D ITEM 10 / spec §4) A cancelled call
                    // used to reply "timeout" for EVERY cancellation —
                    // including a user cancel — so the UI misreported
                    // "cancelled" as "timed out". Only a genuine
                    // withTimeout expiry (TimeoutCancellationException)
                    // replies "timeout"; any other
                    // CancellationException is a user cancel and
                    // replies "cancelled". A JS side that already
                    // timed out ignores the late reply (__zaynReply
                    // is a no-op once pending is deleted).
                    val response = try {
                        // (v1.0.12 §7) Thread the bridge id through so
                        // play() can log it and dedup a repeated id.
                        zaynEngine.call(method, params, id)
                    } catch (e: TimeoutCancellationException) {
                        engineError("timeout", "Engine timed out — try again")
                    } catch (e: CancellationException) {
                        engineError("cancelled", "Cancelled")
                    }
                    engineJobs.remove(id)
                    engineReply(id, response)
                }
                engineJobs[id] = job
            }

            @JavascriptInterface
            fun cancel(id: String) {
                engineJobs.remove(id)?.cancel()
            }
        }, "ZaynEngineNative")

        // The native splash already showed (?bootsplash=0 skips the
        // in-WebView splash so the user is not shown it twice).
        webView.loadUrl("file:///android_asset/zaynplay-app.html?bootsplash=0&form=$form")

        // (Phase 1 native Home) Flag read BEFORE setContentView (see
        // useComposeHome); applied here, after zaynEngine exists. When on,
        // the WebView is hidden and Compose Home takes the screen — but the
        // page still loads underneath: it owns Details/Search/Player/
        // Settings and the JS state the navigation seam needs. When off,
        // nothing here runs and behaviour is exactly v2.1.18.
        if (composeHomeEnabled) {
            val vm = ViewModelProvider(
                this,
                object : ViewModelProvider.Factory {
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        @Suppress("UNCHECKED_CAST")
                        return HomeViewModel(zaynEngine, engineStore, form, ::onComposeNavigate) as T
                    }
                },
            )[HomeViewModel::class.java]
            homeViewModel = vm
            vm.onProviderSelected = ::syncJsProvider
            composeHomeView = findViewById(R.id.compose_home)
            // D1: re-point after ViewModel recreation (activity recreation
            // reuses the retained VM, whose engine/onNavigate/form may be stale).
            vm.onNavigate = ::onComposeNavigate
            vm.updateEngine(zaynEngine)
            vm.formFactor = form
            // D13: a recreated activity restores the detour (JS Home), not Compose Home.
            val restoredDetour = savedInstanceState?.getBoolean("composeDetourActive", false) == true
            if (restoredDetour) {
                composeDetourActive = true
                composeHomeView.visibility = View.GONE
                webView.visibility = View.VISIBLE
            } else {
                webView.visibility = View.GONE
                composeHomeView.visibility = View.VISIBLE
            }
            // D13: process-death tab restore (VM retention covers plain recreation).
            savedInstanceState?.getString("composeSelectedKey")?.let { vm.applySavedProvider(it) }
            HomeUiHost.attach(composeHomeView, vm)
        }

        // (Phase 2 native Browse) Flag read BEFORE setContentView (see
        // useComposeBrowse); applied here, after zaynEngine exists. When
        // on, the Browse ComposeView is mounted but stays GONE until a
        // Browse destination is shown (dock tab, Home See All/search, or
        // the go() restore hook). When off, nothing here runs.
        if (composeBrowseEnabled) {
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
            bvm.onNavigate = ::onComposeBrowseNavigate
            bvm.updateEngine(zaynEngine)
            bvm.formFactor = form
            bvm.healedBridge = healedTitlesBridge
            composeBrowseView = findViewById(R.id.compose_browse)
            // Process-death restore: a Browse detour (WebView visible) wins;
            // otherwise a saved Browse stack restores the Browse screen.
            val restoredBrowseDetour = savedInstanceState?.getBoolean("composeBrowseDetourActive", false) == true
            val restoredBrowseStack = savedInstanceState?.getString("composeBrowseStack")
                ?.let { BrowseDestination.decodeStack(it) }.orEmpty()
            if (restoredBrowseDetour) {
                composeBrowseDetourActive = true
                composeBrowseView.visibility = View.GONE
                webView.visibility = View.VISIBLE
            } else if (restoredBrowseStack.isNotEmpty()) {
                if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
                webView.visibility = View.GONE
                composeBrowseView.visibility = View.VISIBLE
                bvm.restoreStack(restoredBrowseStack)
            }
            BrowseUiHost.attach(composeBrowseView, bvm)
        }

        // (Phase 3 native Account & Settings, Phase 5A native boot login)
        // Flag read BEFORE setContentView (see useComposeAccountSettings);
        // applied here, after zaynEngine exists. Browse shape, not Home
        // shape: the Account ComposeView is mounted but stays GONE until
        // an Account destination is shown (Settings/Downloads/Login from
        // the dock or a Home/Browse detour). (Phase 5A) The mount is NO
        // LONGER gated on the flag: the native Login is the boot entry
        // point for a signed-out user, so the ViewModel must exist even
        // when the flag is off. The flag still gates the
        // Settings/Downloads/Profile detours (showAccountView /
        // restoreComposeAccount) exactly as before.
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
        composeAccountView = findViewById(R.id.compose_account)
        val restoredAccountDetour = savedInstanceState?.getBoolean("composeAccountDetourActive", false) == true
        val restoredAccountStack = savedInstanceState?.getString("composeAccountStack")
            ?.let { AccountDestination.decodeStack(it) }.orEmpty()
        val restoredBootLogin = savedInstanceState?.getBoolean("bootLoginActive", false) == true
        if (restoredAccountDetour) {
            composeAccountDetourActive = true
            composeAccountView.visibility = View.GONE
            webView.visibility = View.VISIBLE
        } else if (restoredAccountStack.isNotEmpty()) {
            if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
            if (::composeBrowseView.isInitialized) composeBrowseView.visibility = View.GONE
            webView.visibility = View.GONE
            composeAccountView.visibility = View.VISIBLE
            avm.restoreStack(restoredAccountStack)
        }
        // (Phase 5A) Rotation / process death mid-OTP: the boot-login
        // state survives recreation like the other Compose detour
        // flags, so the user is not dropped to WebView Home. A
        // restored stack already made the view visible above; only
        // re-show Login when no stack survived the kill.
        if (restoredBootLogin) {
            bootLoginActive = true
            avm.bootLoginMode = true
            if (restoredAccountStack.isEmpty() && !restoredAccountDetour) {
                if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
                if (::composeBrowseView.isInitialized) composeBrowseView.visibility = View.GONE
                if (::composeProvidersView.isInitialized) composeProvidersView.visibility = View.GONE
                webView.visibility = View.GONE
                composeAccountView.visibility = View.VISIBLE
                avm.navigateTo(AccountDestination.Login)
            }
        }
        AccountUiHost.attach(composeAccountView, avm)

        // (Phase 5A) Boot login decision, once the engine exists: the
        // encrypted-store token is the synchronous signed-in truth, so
        // no bridge round-trip is needed. Signed-in -> nothing (the
        // WebView boots to Home as today); signed-out -> native Compose
        // Login on top of the WebView Home underneath. Skipped when a
        // boot-login state was just restored (handled in the mount
        // above) — decideBootLogin guards that itself.
        decideBootLogin()

        // (Phase 4 native Providers) Flag read BEFORE setContentView
        // (see useComposeProviders); applied here, after zaynEngine
        // exists. Account shape, not Home shape: the Providers
        // ComposeView is mounted but stays GONE until a Providers
        // destination is shown (Settings Providers row, Home "Open
        // Provider" via ZP_openSettings, or the ZP_openSettings hook).
        // When off, nothing here runs.
        if (composeProvidersEnabled) {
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
            composeProvidersView = findViewById(R.id.compose_providers)
            val restoredProvidersDetour = savedInstanceState?.getBoolean("composeProvidersDetourActive", false) == true
            val restoredProvidersStack = savedInstanceState?.getString("composeProvidersStack")
                ?.let { ProvidersDestination.decodeStack(it) }.orEmpty()
            if (restoredProvidersDetour) {
                composeProvidersDetourActive = true
                composeProvidersView.visibility = View.GONE
                webView.visibility = View.VISIBLE
            } else if (restoredProvidersStack.isNotEmpty()) {
                if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
                if (::composeBrowseView.isInitialized) composeBrowseView.visibility = View.GONE
                if (::composeAccountView.isInitialized) composeAccountView.visibility = View.GONE
                webView.visibility = View.GONE
                composeProvidersView.visibility = View.VISIBLE
                pvm.restoreStack(restoredProvidersStack)
            }
            ProvidersUiHost.attach(composeProvidersView, pvm)
        }

        // (Phase 5B native Player Controls) Flag read BEFORE setContentView
        // (see useComposePlayer); applied here, after zaynEngine exists.
        // Providers shape: the ComposeView is mounted but stays GONE until
        // onPlayerStageRect reports the stage visible. When off, nothing
        // here runs and the WebView player is untouched.
        if (composePlayerEnabled) {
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
            composePlayerView = findViewById(R.id.compose_player)
            composePlayerView.visibility = View.GONE
            // Toolbar / opening-overlay Back re-dispatches through the
            // normal Back path: the player branch pops panels first, then
            // falls through to the page's goBack() (exitPlayerCleanup).
            PlayerUiHost.attach(composePlayerView, plvm) {
                onBackPressedDispatcher.onBackPressed()
            }
            playerPipManager = ZaynPictureInPictureManager(
                activity = this,
                scope = plvm.viewModelScope,
                onTogglePlayback = { plvm.togglePlayback() },
                onPausePlayback = { plvm.pausePlayback() },
            )
            playerPipManager?.register()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // (Phase 5B native Player) The native player sits on top of
                // the WebView, so its Back goes first: pop a panel/modal,
                // otherwise fall through to the page's goBack()
                // (exitPlayerCleanup) below. The ComposeView is visible
                // only while the stage is open.
                if (composePlayerEnabled &&
                    ::composePlayerView.isInitialized && composePlayerView.visibility == View.VISIBLE
                ) {
                    val plvm = playerViewModel
                    if (plvm != null && plvm.popBack()) return
                }
                // (Phase 4 native Providers) On a Compose Providers screen
                // the WebView is hidden, so its JS goBack() never sees the
                // press — pop the Compose Providers back stack (clean pop,
                // one destination per press); at the Providers root, native
                // double-back-to-exit (same toast as the JS root path).
                if (composeProvidersEnabled && !composeProvidersDetourActive &&
                    ::composeProvidersView.isInitialized && composeProvidersView.visibility == View.VISIBLE
                ) {
                    val pvm = providersViewModel
                    if (pvm != null && pvm.popBack()) return
                    val now = SystemClock.uptimeMillis()
                    if (now - lastProvidersBackPress < 2000) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    } else {
                        lastProvidersBackPress = now
                        Toast.makeText(this@MainActivity, "বের হতে আবার Back চাপুন", Toast.LENGTH_SHORT).show()
                    }
                    return
                }
                // (Phase 3 native Account & Settings) On a Compose Account
                // screen the WebView is hidden, so its JS goBack() never
                // sees the press — pop the Compose Account back stack
                // (clean pop, one destination per press — the two-level
                // Settings back of the WebView, audit §11.1); at the
                // Account root, native double-back-to-exit (same toast).
                // (Phase 5A) Also covers the boot-login visible state:
                // the Account view is always mounted now, and the Login
                // root double-backs to exit (same toast) — never Home.
                if ((composeAccountSettingsEnabled || bootLoginActive) && !composeAccountDetourActive &&
                    ::composeAccountView.isInitialized && composeAccountView.visibility == View.VISIBLE
                ) {
                    val avm = accountViewModel
                    if (avm != null && avm.popBack()) return
                    val now = SystemClock.uptimeMillis()
                    if (now - lastAccountBackPress < 2000) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    } else {
                        lastAccountBackPress = now
                        Toast.makeText(this@MainActivity, "বের হতে আবার Back চাপুন", Toast.LENGTH_SHORT).show()
                    }
                    return
                }
                // (Phase 2 native Browse) On a Compose Browse screen the
                // WebView is hidden, so its JS goBack() never sees the
                // press — pop the Compose Browse back stack (clean pop,
                // Q11); at the Browse root, native double-back-to-exit
                // (same toast as the JS root path).
                if (composeBrowseEnabled && !composeBrowseDetourActive &&
                    ::composeBrowseView.isInitialized && composeBrowseView.visibility == View.VISIBLE
                ) {
                    val bvm = browseViewModel
                    if (bvm != null && bvm.popBack()) return
                    val now = SystemClock.uptimeMillis()
                    if (now - lastBrowseBackPress < 2000) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    } else {
                        lastBrowseBackPress = now
                        Toast.makeText(this@MainActivity, "বের হতে আবার Back চাপুন", Toast.LENGTH_SHORT).show()
                    }
                    return
                }
                // D2: on Compose Home the WebView is hidden, so its JS
                // goBack() never sees the press — native double-back here
                // (same toast as the JS root path).
                if (composeHomeEnabled && !composeDetourActive &&
                    ::composeHomeView.isInitialized && composeHomeView.visibility == View.VISIBLE
                ) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastComposeBackPress < 2000) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    } else {
                        lastComposeBackPress = now
                        Toast.makeText(this@MainActivity, "বের হতে আবার Back চাপুন", Toast.LENGTH_SHORT).show()
                    }
                    return
                }
                // Let the UI handle Back first (close a sheet, or go Home);
                // only leave the app when the UI is already on Home.
                // (audit P2 #43 / W1-2) The three-way reply keeps the
                // old behaviour exactly once the page JS is up
                // ('handled' = JS took the press; 'exit' = JS is on its
                // Home root and wants out) and fixes the pre-JS window:
                // a missing ZaynApp used to evaluate to false and finish
                // on ONE press with no toast. 'notready' now runs the
                // native double-back toast instead — first press toasts,
                // second within 2 s exits.
                webView.evaluateJavascript("window.ZaynApp ? (ZaynApp.goBack() ? 'handled' : 'exit') : 'notready'") { result ->
                    val verdict = result?.trim('"') ?: "notready"
                    if (verdict == "handled") return@evaluateJavascript
                    if (verdict == "exit") {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        return@evaluateJavascript
                    }
                    val now = SystemClock.uptimeMillis()
                    if (now - lastEarlyBackPress < 2000) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    } else {
                        lastEarlyBackPress = now
                        Toast.makeText(this@MainActivity, "বের হতে আবার Back চাপুন", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })
    }

    /** D13: persist the Compose detour + selected tab across recreation / process death. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (composeHomeEnabled) {
            outState.putBoolean("composeDetourActive", composeDetourActive)
            homeViewModel?.uiState?.value?.selectedKey?.let { outState.putString("composeSelectedKey", it) }
        }
        if (composeBrowseEnabled) {
            outState.putBoolean("composeBrowseDetourActive", composeBrowseDetourActive)
            browseViewModel?.uiState?.value?.backStack?.let { stack ->
                if (stack.isNotEmpty()) outState.putString("composeBrowseStack", BrowseDestination.encodeStack(stack))
            }
        }
        // (Phase 5A) The Account view is always mounted now, so its
        // stack is saved whenever it exists — not only when the
        // Settings flag is on. bootLoginActive rides with it so a
        // mid-OTP kill restores the boot login, not WebView Home.
        if (::composeAccountView.isInitialized) {
            outState.putBoolean("composeAccountDetourActive", composeAccountDetourActive)
            outState.putBoolean("bootLoginActive", bootLoginActive)
            accountViewModel?.uiState?.value?.backStack?.let { stack ->
                if (stack.isNotEmpty()) outState.putString("composeAccountStack", AccountDestination.encodeStack(stack))
            }
        }
        if (composeProvidersEnabled) {
            outState.putBoolean("composeProvidersDetourActive", composeProvidersDetourActive)
            providersViewModel?.uiState?.value?.backStack?.let { stack ->
                if (stack.isNotEmpty()) outState.putString("composeProvidersStack", ProvidersDestination.encodeStack(stack))
            }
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
        // Night mode changed (system theme switch): repaint the WebView
        // background; the page itself re-themes live via matchMedia.
        // (v1.0.5 A2) NEVER repaint opaque while the player is fullscreen:
        // the old unconditional reset hid the video on every rotation /
        // theme change and recovery depended entirely on a page re-report.
        // While fullscreen, re-apply the hole from the last known-good
        // rect at once instead of waiting for the page.
        if (isPlayerFullscreen) {
            reassertVideoHole()
        } else {
            setWebViewBackground(currentBackgroundColor())
            // (combined fix) Repaint the nav bar on every config change
            // (system theme flip): it was set once at window creation
            // and a light nav bar stayed light after the page went dark.
            window.navigationBarColor = currentBackgroundColor()
            pushThemeToWebView()
        }
        // The rotation re-lays the window and drops the immersive hide:
        // re-hide the bars while the player is fullscreen (posted so it
        // runs after the new layout is applied).
        if (isPlayerFullscreen) {
            setImmersiveMode(true)
            window.decorView.post { if (isPlayerFullscreen) setImmersiveMode(true) }
            // The stage moved: ask the page to re-report its rect so the
            // native video surface follows the new layout.
            webView.evaluateJavascript("window.__zaynReportStage && window.__zaynReportStage()", null)
            // (v1.0.14 G3) Rotation can lose the SurfaceTexture while the
            // hole looks fine — verify it 200 ms after layout and recover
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
        // FIX 6: pause the WebView with the activity — its JS timers and
        // rendering stop while the user is in another app, so nothing
        // keeps running (or playing) in the background.
        webView.onPause()
        webView.pauseTimers()
        // (v1.0.14 G2) Remember whether playback was playing BEFORE
        // pausing, so onResume can surface the paused state.
        wasPlayingAtPause = ::zaynPlayer.isInitialized && zaynPlayer.isPlaying()
        // Phase C: pause playback too (audio must not keep playing when
        // the user leaves the app).
        if (::zaynPlayer.isInitialized) zaynPlayer.pauseForBackground()
        // (v1.0.12 §8) Activity state for the diagnostics lines.
        if (::zaynPlayer.isInitialized) zaynPlayer.activityState = "paused"
    }

    override fun onResume() {
        super.onResume()
        startSystemVolumeObserver()
        // (v0.2.6) Re-point CommonActivity at this activity on every
        // resume, so plugins always see the live one.
        CommonActivity.setActivityInstance(this)
        // FIX 6: resume the WebView's rendering as soon as the activity
        // returns, so the last screen repaints at once instead of leaving
        // a black frame (window/WebView background) while it catches up.
        // The activity was never pausing the WebView before, so a warm
        // return from Recents showed black until the WebView redrew.
        webView.onResume()
        webView.resumeTimers()
        // (combined fix) Re-sync the theme into the WebView on every
        // resume: a native-side change while backgrounded (or a system
        // flip the page's matchMedia listener missed) otherwise leaves
        // the page on the old theme. Harmless no-op before the page
        // defines zpApplyNativeTheme.
        pushThemeToWebView()
        // Returning to the activity (e.g. after the transient bars were
        // swiped in, or after another app) must not leave the status bar
        // visible over fullscreen video.
        if (isPlayerFullscreen) setImmersiveMode(true)
        // (v1.0.12 §8) Activity state for the diagnostics lines.
        if (::zaynPlayer.isInitialized) zaynPlayer.activityState = "resumed"
        // (v1.0.12 §9) Activity-resume recovery: returning from another app
        // must not leave the hole closed — re-assert it and re-report the
        // stage rect while fullscreen.
        if (isPlayerFullscreen) {
            reassertVideoHole()
            webView.evaluateJavascript("window.__zaynReportStage && window.__zaynReportStage()", null)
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
                    pushEngineEvent("playerState", snapshot)
                }
            }
        }
        wasPlayingAtPause = false
    }

    override fun onDestroy() {
        // (Phase 5B native Player) Unregister the PiP RemoteAction receiver.
        playerPipManager?.unregister()
        stopSystemVolumeObserver()
        // Engine bridge: drop in-flight calls and stop the IO scope.
        engineJobs.values.forEach { it.cancel() }
        engineJobs.clear()
        engineScope.cancel()
        // Phase C: release the player + stop downloads.
        if (::zaynPlayer.isInitialized) zaynPlayer.release()
        if (::zaynDownloads.isInitialized) zaynDownloads.shutdown()
        // (v1.0.28 item 7) Explicit WebView destroy on activity
        // destroy ONLY — never on backgrounding (that would lose
        // session / scroll state). Interfaces removed first. No
        // cache clear on launch/transition anywhere: login, session
        // and storage must survive (no fetch-reduction was found that
        // is provably safe, so none was made — see IMPLEMENT doc).
        if (::webView.isInitialized) {
            try {
                webView.removeJavascriptInterface("ZaynEngineNative")
                webView.removeJavascriptInterface("ZaynAppNative")
                webView.destroy()
            } catch (e: Exception) {
            }
        }
        super.onDestroy()
    }

    /**
     * Engine bridge dispatcher (phase B): all methods live in ZaynEngine
     * (E1–E11 + E26–E28 real; the rest engine_not_ready until Phase C).
     * Runs on the IO coroutine scope — never on the WebView thread, never
     * on main.
     */
    private fun engineError(code: String, message: String): JSONObject =
        JSONObject().put("ok", false).put("code", code).put("message", message)

    /** Push a one-way engine event into the page (window.__zaynEvent).
     * (v1.0.20 P20-B5) Events queue until the page signals readiness:
     * every event is enqueued first, then delivered in order as soon
     * as __zaynEvent exists — so a pluginsChanged fired before the
     * page's JS loads can no longer vanish silently. A readiness probe
     * re-attempts delivery on every push while the page is not ready;
     * onPageFinished flushes the queue. */
    // (v1.0.22 C ITEM 8) System volume, both ways: the player writes
    // STREAM_MUSIC (see ZaynPlayer applySystemVolume) and
    // this observer reports outside changes (hardware buttons / system
    // UI) back into the page + both engines' snapshots. The page handler
    // (__zaynSystemVolume) updates UI only and never calls back into the
    // engine, so the echo of the player's own write cannot loop.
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
                runOnUiThread {
                    if (::webView.isInitialized) {
                        webView.evaluateJavascript(
                            "window.__zaynSystemVolume && window.__zaynSystemVolume($frac)",
                            null,
                        )
                    }
                }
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
        // (v1.0.14 P4 rank 5) Stamp the bridge version on every event so
        // the page can ignore events from a mismatched bridge.
        if (!data.has("v")) data.put("v", 1)
        runOnUiThread {
            if (!::webView.isInitialized) return@runOnUiThread
            enqueueEngineEvent(name, data)
            if (pageJsReady) {
                flushPendingEngineEvents()
                return@runOnUiThread
            }
            webView.evaluateJavascript("typeof window.__zaynEvent === 'function' ? '1' : '0'") { result ->
                runOnUiThread {
                    if (!::webView.isInitialized) return@runOnUiThread
                    if (result?.trim('"') == "1") {
                        pageJsReady = true
                        flushPendingEngineEvents()
                    }
                }
            }
        }
    }

    private fun deliverEngineEvent(name: String, data: JSONObject) {
        webView.evaluateJavascript(
            "window.__zaynEvent && window.__zaynEvent(${JSONObject.quote(name)}, $data)",
            null,
        )
    }

    private fun enqueueEngineEvent(name: String, data: JSONObject) {
        if (pendingEngineEvents.size >= 64) {
            // Drop the oldest droppable event first; pluginsChanged is
            // the boot trigger and is never dropped for a newer event.
            val idx = pendingEngineEvents.indexOfFirst { it.first != "pluginsChanged" }
            if (idx >= 0) pendingEngineEvents.removeAt(idx) else pendingEngineEvents.removeFirst()
        }
        pendingEngineEvents.addLast(name to data)
    }

    private fun flushPendingEngineEvents() {
        if (!::webView.isInitialized) return
        while (pendingEngineEvents.isNotEmpty()) {
            val (name, data) = pendingEngineEvents.removeFirst()
            deliverEngineEvent(name, data)
        }
    }

    /** Post a bridge reply to the main thread, then into the page. */
    private fun engineReply(id: String, response: JSONObject) {
        // (v1.0.14 P4 rank 9) A reply into a finishing/destroyed activity
        // is a WebView call into a dead page — skip it (the JS side has
        // already timed out or gone away with the activity).
        if (isFinishing || isDestroyed) return
        val idJson = JSONObject.quote(id)
        runOnUiThread {
            if (::webView.isInitialized) {
                webView.evaluateJavascript("window.__zaynReply($idJson, $response)", null)
            }
        }
    }

    /** (repo-fix-2 stale frame) The surface may only show once the
     *  current play has rendered a frame: the TextureView keeps the
     *  previous title's last frame after stop(), and an ungated VISIBLE
     *  at stage-open re-exposed it before the new stream's first frame.
     *  ZaynPlayer owns the flag (armed at stop/play, cleared on first
     *  frame); INVISIBLE keeps the layout size, so the prepare gate +
     *  stage rect still work while hidden. */
    private fun surfaceTargetVisibility(): Int =
        if (::zaynPlayer.isInitialized && zaynPlayer.awaitingFirstFrame) View.INVISIBLE else View.VISIBLE

    /**
     * P0 overlay positioning (engine-design.md §5.5/§7.2).
     *
     * The page reports the player stage rect in CSS px plus the viewport
     * size (window.innerWidth/innerHeight). The scale from CSS px to
     * physical px is webView.width / viewportWidth — exact for any
     * viewport configuration, no density guess. The surface is visible ONLY
     * while the page says the player is open and fullscreen; otherwise
     * it is GONE (never a black rectangle over the UI). The last rect is
     * kept so a rotation can re-apply it once the page re-reports.
     */
    private fun onPlayerStageRect(rect: JSONObject) {
        lastStageRect = rect
        runOnUiThread {
            if (!::playerSurface.isInitialized || !::webView.isInitialized) return@runOnUiThread
            val visible = rect.optBoolean("visible", false)
            val x = rect.optDouble("x", 0.0)
            val y = rect.optDouble("y", 0.0)
            val w = rect.optDouble("w", 0.0)
            val h = rect.optDouble("h", 0.0)
            val vw = rect.optDouble("vw", 0.0)
            val vh = rect.optDouble("vh", 0.0)
            if (!visible) {
                playerSurface.visibility = View.GONE
                // (Phase 5B native Player) Stage closed: hide the native
                // controls and remove the runtime CSS that hides the
                // page's own controls.
                updateComposePlayerVisibility(false)
                // The page repaints its own backgrounds; restore the
                // WebView background so a transparent hole never shows the
                // window behind the UI.
                if (::webView.isInitialized) setWebViewBackground(currentBackgroundColor())
                // (combined fix) Same repaint for the nav bar: the theme
                // path restores the WebView bg here, and the nav bar must
                // follow the same resolved night/day colour.
                window.navigationBarColor = currentBackgroundColor()
                // (v1.0.5 A1) Log the FULL payload on every call — V1.0.4
                // logged method + id only, so whether the last on-phone
                // report was visible=true or false was unknowable.
                EngineLogger.log(
                    "playerStage",
                    "visible=false x=$x y=$y w=$w h=$h vw=$vw vh=$vh " +
                        "fsOn=${rect.optBoolean("fsOn", false)} stg=${rect.optBoolean("stg", false)} " +
                        "scrId=${rect.optString("scrId", "")} nativeVideo=${rect.optBoolean("nativeVideo", false)} " +
                        "surface=GONE webViewBg=#%08X".format(lastWebViewBgColor),
                )
                return@runOnUiThread
            }
            // (v1.0.12 §10) Skip-if-unchanged: an identical rect with the
            // visibility already correct and the probe already running is a
            // no-op — return after logging nothing. (The D4 probe-start log
            // below fires only when the probe actually restarts, so it is
            // not lost: a reopened stage has the surface GONE, which fails
            // the visibility condition and never skips.)
            val lastGood = lastGoodStageRect
            if (lastGood != null && frameProbeRunning &&
                Math.abs(x - lastGood.optDouble("x", 0.0)) <= 1 &&
                Math.abs(y - lastGood.optDouble("y", 0.0)) <= 1 &&
                Math.abs(w - lastGood.optDouble("w", 0.0)) <= 1 &&
                Math.abs(h - lastGood.optDouble("h", 0.0)) <= 1 &&
                Math.abs(vw - lastGood.optDouble("vw", 0.0)) <= 1 &&
                Math.abs(vh - lastGood.optDouble("vh", 0.0)) <= 1 &&
                playerSurface.visibility == View.VISIBLE &&
                lastWebViewBgColor == Color.TRANSPARENT
            ) {
                return@runOnUiThread
            }
            // Transparent WebView background while the surface shows, so
            // the page's transparent stage hole reveals the video below.
            if (::webView.isInitialized) setWebViewBackground(Color.TRANSPARENT)
            // (v1.0.9) No raw-Surface attach here: the view is attached
            // via setVideoTextureView in ZaynPlayer.ensurePlayer; a
            // setVideoSurface call would remove Media3's listener.
            // (v1.0.4) The surface must be shown whenever the page says
            // the player is open, even if this report's rect is degenerate
            // (a 0-size rect used to leave it GONE while the page showed
            // the player as open). Positioning follows on the next report.
            // (repo-fix-2 stale frame) Shown = VISIBLE only once the
            // current play's first frame has rendered; until then
            // INVISIBLE, so the hole never opens onto the previous
            // title's last frame.
            playerSurface.visibility = surfaceTargetVisibility()
            // (Phase 5B native Player) Stage open: show the native
            // controls (flag on only) and hide the page's own controls
            // with a runtime <style> so they are never visible-but-dead.
            updateComposePlayerVisibility(true)
            // (v1.0.11 D4) Log probe start on EVERY stage-open, even when
            // the probe is already running from an earlier play: the old
            // code logged only on a texId change, so a running probe left
            // no line in the log and the L1 negative rested on inference.
            EngineLogger.log(
                "player",
                "player texture frame probe started alreadyRunning=$frameProbeRunning",
            )
            // (v1.0.10 L1) Start the frame-arrival probe now that the stage
            // is open (it stops itself when the surface goes GONE).
            startFrameProbe()
            // (v1.0.8) Post-stage-open surface-state check (see postSurfaceCheck).
            postSurfaceCheck()
            // (v1.0.5 A4) A degenerate rect must NOT leave the surface at
            // its 1dp×1dp XML size: apply the last known-good rect, or the
            // full WebView size when no good rect exists yet.
            val degenerate = vw <= 0 || vh <= 0 || webView.width <= 0 || w <= 0 || h <= 0
            if (degenerate) {
                val good = lastGoodStageRect
                if (good != null && webView.width > 0) {
                    applyStageRect(good)
                } else if (webView.width > 0 && webView.height > 0) {
                    applyStageRectPx(0, 0, webView.width, webView.height)
                }
                EngineLogger.log(
                    "playerStage",
                    "visible=true DEGENERATE x=$x y=$y w=$w h=$h vw=$vw vh=$vh " +
                        "fsOn=${rect.optBoolean("fsOn", false)} stg=${rect.optBoolean("stg", false)} " +
                        "scrId=${rect.optString("scrId", "")} nativeVideo=${rect.optBoolean("nativeVideo", false)} " +
                        "fell back to lastGoodRect=${good != null} " +
                        // (v1.0.11 D4) Hardware acceleration at stage-open:
                        // a TextureView draws nothing in a software window.
                        "hwAccel window=${window.decorView.isHardwareAccelerated} webView=${webView.isHardwareAccelerated} " +
                        "surface=${surfaceState()} webViewBg=#%08X".format(lastWebViewBgColor),
                )
                return@runOnUiThread
            }
            lastGoodStageRect = rect
            applyStageRect(rect)
            EngineLogger.log(
                "playerStage",
                "visible=true x=$x y=$y w=$w h=$h vw=$vw vh=$vh " +
                    "fsOn=${rect.optBoolean("fsOn", false)} stg=${rect.optBoolean("stg", false)} " +
                    "scrId=${rect.optString("scrId", "")} nativeVideo=${rect.optBoolean("nativeVideo", false)} " +
                    // (v1.0.11 D4) Hardware acceleration at stage-open:
                    // a TextureView draws nothing in a software window.
                    "hwAccel window=${window.decorView.isHardwareAccelerated} webView=${webView.isHardwareAccelerated} " +
                    "surface=${surfaceState()} webViewBg=#%08X".format(lastWebViewBgColor),
            )
        }
    }

    /**
     * (Phase 5B native Player) Show/hide the native Compose player with
     * the stage rect. When showing, inject a runtime <style> that hides
     * the page's own player controls (they would otherwise sit above the
     * video but below the ComposeView — visible yet dead) and read the
     * title metadata from the page DOM (the stage rect carries geometry
     * only). When hiding, remove the style so the fallback is exactly
     * as today. Flag OFF = no-op. The HTML file is untouched; the style
     * element lives only in the live DOM.
     */
    private fun updateComposePlayerVisibility(visible: Boolean) {
        if (!composePlayerEnabled) return
        if (!::composePlayerView.isInitialized) return
        val plvm = playerViewModel
        if (visible) {
            if (composePlayerView.visibility != View.VISIBLE) {
                composePlayerView.visibility = View.VISIBLE
                plvm?.onStageVisible()
            }
            if (!nativePlayerCssInjected) {
                nativePlayerCssInjected = true
                webView.evaluateJavascript(
                    "(function(){var s=document.getElementById('zayn-native-player');" +
                        "if(!s){s=document.createElement('style');s.id='zayn-native-player';" +
                        "s.textContent='#scr-player .v-top,#scr-player .v-center,#scr-player .v-bottom,#scr-player .vshade,#scr-player .tap-zone,#scr-player .seek-pill,#scr-player .time-pill,#scr-player .rate-pill,#scr-player .gesture-pill,#scr-player .vol-rail,#scr-player .skip-intro,#scr-player .up-next,#scr-player .v-watermark,#scr-player #sub-overlay,#scr-player .p-err-banner,#srv-load-screen{display:none !important}';" +
                        "document.head.appendChild(s);} return 'ok';})()",
                    null,
                )
                readPlayerMetadata()
            }
        } else {
            if (composePlayerView.visibility != View.GONE) {
                composePlayerView.visibility = View.GONE
            }
            if (nativePlayerCssInjected) {
                nativePlayerCssInjected = false
                webView.evaluateJavascript(
                    "(function(){var s=document.getElementById('zayn-native-player');if(s){s.remove();} return 'ok';})()",
                    null,
                )
            }
        }
    }

    /**
     * (Phase 5B native Player) Read the player title metadata from the
     * page DOM: #p-title is the title, #p-vsub is "Series • 2024" or
     * "Movie • 2024" (plus " • source" while a source is playing —
     * zaynplay-app.html:5023,5383), #stage-img is the artwork (its
     * placeholder is a data: GIF, filtered out here). The DOM carries no
     * season/episode numbers, so those stay null — never invented.
     */
    private fun readPlayerMetadata() {
        val plvm = playerViewModel ?: return
        if (!::webView.isInitialized) return
        webView.evaluateJavascript(
            "(function(){var t=document.getElementById('p-title');return t?t.textContent:'';})()",
        ) { titleResult ->
            val title = jsStringResult(titleResult).trim()
            webView.evaluateJavascript(
                "(function(){var s=document.getElementById('p-vsub');return s?s.textContent:'';})()",
            ) { subResult ->
                val sub = jsStringResult(subResult).trim()
                webView.evaluateJavascript(
                    "(function(){var i=document.getElementById('stage-img');var s=i?i.getAttribute('src'):'';return (s&&s.indexOf('data:')===0)?'':s;})()",
                ) { imgResult ->
                    val img = jsStringResult(imgResult).trim()
                    val parts = sub.split("•").map { it.trim() }
                    val isSeries = parts.firstOrNull()?.equals("Series", ignoreCase = true) == true
                    val provider = parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: ""
                    plvm.setMetadata(
                        title = title,
                        streamTitle = title,
                        providerName = provider,
                        releaseInfo = sub.takeIf { it.isNotBlank() && it != "—" },
                        seasonNumber = null,
                        episodeNumber = null,
                        episodeTitle = null,
                        artworkUrl = img.takeIf { it.isNotBlank() },
                        isSeries = isSeries,
                    )
                }
            }
        }
    }

    /** evaluateJavascript returns a JSON-encoded string literal ("..."
     *  with escapes); decode it to the plain string. */
    private fun jsStringResult(result: String?): String {
        val raw = result?.trim() ?: return ""
        if (raw == "null") return ""
        return runCatching {
            org.json.JSONTokener(raw).nextValue() as? String ?: ""
        }.getOrDefault("")
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // (Phase 5B native Player) Nuvio's system PiP: enter on Home /
        // recents only while the native player is up (API 26-30; API 31+
        // auto-enters via setAutoEnterEnabled in the manager).
        val plvm = playerViewModel
        if (composePlayerEnabled && ::composePlayerView.isInitialized &&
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

    /** Position/size the surface from a stage rect (CSS px -> physical px). */
    private fun applyStageRect(rect: JSONObject) {
        val vw = rect.optDouble("vw", 0.0)
        if (vw <= 0 || webView.width <= 0) return
        val scale = webView.width / vw
        applyStageRectPx(
            (rect.optDouble("x", 0.0) * scale).toInt(),
            (rect.optDouble("y", 0.0) * scale).toInt(),
            (rect.optDouble("w", 0.0) * scale).toInt().coerceAtLeast(1),
            (rect.optDouble("h", 0.0) * scale).toInt().coerceAtLeast(1),
        )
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
        val probe = object : Runnable {
            override fun run() {
                if (!frameProbeRunning) return
                if (!::playerSurface.isInitialized ||
                    playerSurface.visibility == View.GONE
                ) {
                    frameProbeRunning = false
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
        playerSurface.post(probe)
    }

    /**
     * (v1.0.5 A3) Re-assert the video hole from the last known-good rect,
     * independently of what the page last reported. Called on every
     * playerState event while the player is open and on config change
     * while fullscreen, so one visible=false report — or a missed report
     * — cannot hide the video for the rest of the session.
     */
    private fun reassertVideoHole() {
        runOnUiThread {
            if (!isPlayerFullscreen) return@runOnUiThread
            if (!::playerSurface.isInitialized || !::webView.isInitialized) return@runOnUiThread
            val good = lastGoodStageRect ?: return@runOnUiThread
            // Log ONLY when the re-assert actually repairs something: this
            // runs on every playerState event (~1/s while playing), and an
            // unconditional log line would flood EngineLogger's 200-line
            // ring buffer and drown the play / error / orientation lines.
            // (repo-fix-2 stale frame) Repair target is the gated
            // visibility: while the current play has no first frame yet,
            // INVISIBLE is correct and must NOT be "repaired" to VISIBLE.
            val targetVis = surfaceTargetVisibility()
            val needsRepair = playerSurface.visibility != targetVis ||
                lastWebViewBgColor != Color.TRANSPARENT
            // (v1.0.12 §10) When nothing needs repair, do nothing: the old
            // unconditional re-apply re-laid the TextureView on every
            // playerState (~1/s) for no reason.
            if (!needsRepair) return@runOnUiThread
            setWebViewBackground(Color.TRANSPARENT)
            playerSurface.visibility = targetVis
            applyStageRect(good)
            if (needsRepair) {
                EngineLogger.log(
                    "playerStage",
                    "re-assert hole from lastGoodRect surface=${surfaceState()} " +
                        "webViewBg=#%08X".format(lastWebViewBgColor),
                )
                // (v1.0.8) A repair is a re-open: re-check the surface state after layout.
                postSurfaceCheck()
            }
        }
    }

    /** (v1.0.5 A1) Single place that changes the WebView background, so the
     * colour in effect is always known (and loggable — there is no getter). */
    private fun setWebViewBackground(color: Int) {
        lastWebViewBgColor = color
        if (::webView.isInitialized) webView.setBackgroundColor(color)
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
     * Status-bar icon colour for normal (non-player) screens: dark icons
     * when the system is in light mode, white icons when dark. The page
     * overrides this live through setStatusBarDarkIcons() whenever its own
     * theme (System / Dark / Light) resolves differently from the system.
     */
    private fun applyStatusBarIconAppearance() {
        val night = resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = !night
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

    private fun currentBackgroundColor(): Int {
        val night = resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return if (night) Color.parseColor("#0A0A0F") else Color.parseColor("#F2F3F7")
    }

    /**
     * (combined fix) Native -> WebView theme push. The sync direction
     * never existed: the WebView pushes every pick to native via the
     * setThemePref bridge, but nothing ever told the page about a
     * native-side change (bridge pick, Compose pick, system flip), so
     * the page could sit on the old theme while every native surface
     * followed the new one. Calls the JS contract
     * window.zpApplyNativeTheme(mode) with the stored pref
     * ('system' | 'dark' | 'light'); the `if(...)` guard makes a call
     * before the page defines it a harmless no-op. Self-posts to the
     * UI thread: evaluateJavascript must run there, and call sites
     * include the @JavascriptInterface bridge (binder thread) and the
     * Compose nav seam (IO thread).
     */
    private fun pushThemeToWebView() {
        runOnUiThread {
            if (!::webView.isInitialized) return@runOnUiThread
            // Mirrors ThemePrefs.kt (prefs "zaynplay", key "theme_pref"):
            // ThemePrefs exposes no read, and this fix touches only
            // MainActivity.kt + RequestsHelper.kt.
            val stored = getSharedPreferences("zaynplay", Context.MODE_PRIVATE)
                .getString("theme_pref", null) ?: "system"
            val mode = if (stored == "dark" || stored == "light") stored else "system"
            // (audit P2 #46d / W7-12) Skip the push — and with it the
            // JS enginePersistSetting('theme') DataStore write + cloud
            // auto-backup re-arm — when the mode is unchanged since
            // the last push. Every onResume used to re-persist the
            // theme. lastPushedThemeMode is reset on every page load
            // start (onPageStarted), so a fresh page always gets its
            // push; a real mode change (setThemePref / system flip)
            // always differs and always pushes.
            if (mode == lastPushedThemeMode) return@runOnUiThread
            lastPushedThemeMode = mode
            webView.evaluateJavascript(
                "if(window.zpApplyNativeTheme){window.zpApplyNativeTheme(${JSONObject.quote(mode)})}",
                null,
            )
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
     * (Phase 1 native Home) Compose Home flag: new EngineStore schema key
     * `composeHome`. Read straight from the DataStore (this
     * runs before EngineStore exists in onCreate) — the same pattern
     * formFactor() uses for `layout`. TEST BRANCH ONLY: absent key ->
     * true, so the native Home mounts on a fresh/upgraded install (the
     * SETTING_DEFAULTS entry is never consulted by this read path).
     * A stored wrapper value is still honoured when present.
     * (PR branch keeps absent key -> false.)
     */
    private fun useComposeHome(): Boolean {
        return try {
            val raw = ZaynPrefsStore.get(this).getWrapper("zayn/settings/composeHome")
            if (raw != null) JSONObject(raw).optBoolean("v", false) else true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * (Phase 2 native Browse) Compose Browse flag: new EngineStore schema
     * key `composeBrowse`. Same read pattern as
     * useComposeHome. TEST BRANCH ONLY: absent key -> true, so the native
     * Browse screens mount on a fresh/upgraded install (the
     * SETTING_DEFAULTS entry is never consulted by this read path).
     * A stored wrapper value is still honoured when present.
     * (PR branch keeps absent key -> false.)
     */
    private fun useComposeBrowse(): Boolean {
        return try {
            val raw = ZaynPrefsStore.get(this).getWrapper("zayn/settings/composeBrowse")
            if (raw != null) JSONObject(raw).optBoolean("v", false) else true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * (Phase 3 native Account & Settings) Compose Account flag: new
     * EngineStore schema key `composeAccountSettings`.
     * Same read pattern as useComposeHome / useComposeBrowse. TEST
     * BRANCH ONLY: absent key -> true, so the native Account screens
     * mount on a fresh/upgraded install (the SETTING_DEFAULTS entry is
     * never consulted by this read path). A stored wrapper value is
     * still honoured when present. (PR branch keeps absent key -> false.)
     */
    private fun useComposeAccountSettings(): Boolean {
        return try {
            val raw = ZaynPrefsStore.get(this).getWrapper("zayn/settings/composeAccountSettings")
            if (raw != null) JSONObject(raw).optBoolean("v", false) else true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * (Phase 4 native Providers) Compose Providers flag: new EngineStore
     * schema key `composeProviders`. Same read pattern as
     * useComposeHome / useComposeBrowse / useComposeAccountSettings.
     * TEST BRANCH ONLY: absent key -> true, so the native Providers
     * pages mount on a fresh/upgraded install (the SETTING_DEFAULTS
     * entry is never consulted by this read path). A stored wrapper
     * value is still honoured when present. (PR branch keeps absent
     * key -> false.)
     */
    private fun useComposeProviders(): Boolean {
        return try {
            val raw = ZaynPrefsStore.get(this).getWrapper("zayn/settings/composeProviders")
            if (raw != null) JSONObject(raw).optBoolean("v", false) else true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * (Phase 5B native Player Controls) Compose Player flag: new
     * EngineStore schema key `composePlayer`. Same read pattern as
     * useComposeProviders. TEST BRANCH ONLY: absent key -> true, so the
     * native player mounts on a fresh/upgraded install (the
     * SETTING_DEFAULTS entry is never consulted by this read path).
     * A stored wrapper value is still honoured when present.
     * (PR branch keeps absent key -> false.)
     */
    private fun useComposePlayer(): Boolean {
        return try {
            val raw = ZaynPrefsStore.get(this).getWrapper("zayn/settings/composePlayer")
            if (raw != null) JSONObject(raw).optBoolean("v", false) else true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * (Phase 3 native Account & Settings) Navigation seam: Compose
     * Account taps navigate into the EXISTING WebView screens only for
     * Player / Providers page / Home. Play goes through the existing
     * openComposePlayer seam via engineCall('downloadOpen') in JS —
     * never a second play path. Theme/layout/battery reuse the same
     * native behaviour the ZaynAppNative interface already implements
     * (small private helpers below, same bodies).
     */
    private fun onComposeAccountNavigate(nav: AccountNav) {
        when (nav) {
            is AccountNav.Go -> when (nav.route) {
                "home" -> showComposeHomeFromAccount()
                "settings", "downloads" -> {
                    showAccountDetour()
                    showWebViewGo(nav.route)
                }
                // D1: Providers page stays WebView — open Settings in the
                // WebView, then the Providers sub-page (ZP_openSettings).
                // (Phase 4) With composeProviders ON, the Providers page
                // opens natively instead (the Phase-3 detour becomes
                // native-to-native); the WebView path below is unchanged.
                "providers-webview" -> {
                    if (composeProvidersEnabled) {
                        showProvidersView(ProvidersDestination.List)
                    } else {
                        showAccountDetour()
                        showWebViewGo("settings")
                        webView.postDelayed({
                            evalSeam("window.ZP_openSettings ? window.ZP_openSettings('g-provider') : false")
                        }, 300)
                    }
                }
                else -> Unit
            }
            is AccountNav.PlayDownload -> {
                showAccountDetour()
                evalSeam("window.engineCall ? window.engineCall('downloadOpen', {id: ${JSONObject.quote(nav.downloadId)}}) : false")
            }
            is AccountNav.OpenBatterySettings -> {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (e: Exception) {
                    EngineLogger.log("settings", "openBatterySettings failed: ${ZaynLogRedactor.redactText(e.message)}")
                }
            }
            is AccountNav.ReloadApp -> {
                val form = formFactor()
                requestedOrientation = formOrientation(form)
                // (combined fix) This runs on Dispatchers.IO
                // (AccountViewModel.setSetting fires the nav after its
                // settingsSet write), so loadUrl must be hopped to the
                // main thread — same CalledFromWrongThreadException class
                // as the post-login black screen.
                runOnUiThread {
                    webView.loadUrl("file:///android_asset/zaynplay-app.html?bootsplash=0&form=$form")
                }
            }
            is AccountNav.SetThemePref -> {
                if (nav.pref == "system" || nav.pref == "dark" || nav.pref == "light") {
                    // (combined fix) This runs on Dispatchers.IO
                    // (AccountViewModel.setSetting fires the nav after its
                    // settingsSet write), so setDefaultNightMode must be
                    // hopped to the main thread — it was called off-thread
                    // here. The engine-store write already happened in
                    // AccountViewModel.setSetting; no second write here.
                    runOnUiThread {
                        ThemePrefs.store(this@MainActivity, nav.pref)
                        AppCompatDelegate.setDefaultNightMode(ThemePrefs.modeFor(nav.pref))
                        window.navigationBarColor = currentBackgroundColor()
                        pushThemeToWebView()
                    }
                }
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
                    Toast.makeText(this@MainActivity, "বের হতে আবার Back চাপুন", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** (Phase 5A) Show the native Compose Login as the boot /
     * signed-out entry point. Bypasses the composeAccountSettingsEnabled
     * flag check for the Login destination ONLY — the flag keeps gating
     * Settings/Downloads/Profile detours exactly as today
     * (showAccountView / restoreComposeAccount). Sets bootLoginActive so
     * Back (system + the Login screen's Back button) double-backs to
     * exit instead of taking a signed-out user Home. Idempotent: a
     * second call while Login is already the top destination does not
     * push a duplicate Login onto the stack. */
    private fun showNativeLogin() {
        if (!::composeAccountView.isInitialized) return
        bootLoginActive = true
        accountViewModel?.bootLoginMode = true
        composeAccountDetourActive = false
        if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
        if (::composeBrowseView.isInitialized) composeBrowseView.visibility = View.GONE
        if (::composeProvidersView.isInitialized) composeProvidersView.visibility = View.GONE
        webView.visibility = View.GONE
        composeAccountView.visibility = View.VISIBLE
        val stack = accountViewModel?.uiState?.value?.backStack
        if (stack?.lastOrNull() !is AccountDestination.Login) accountViewModel?.navigateTo(AccountDestination.Login)
    }

    /** (Phase 5A) Native boot login decision (see the call site in
     * onCreate, after the Account mount): signed-in -> nothing, the
     * WebView boots to Home as today; signed-out -> showNativeLogin().
     * Skipped when a boot-login state was restored, when an Account
     * detour is active, or when the Account view is already visible
     * (e.g. a restored Settings stack for a signed-out user — the
     * boot login must not yank them out of Settings).
     * (audit P2 #43 / W1-3) A non-blank token is not proof the
     * session is alive: after the local decision, validate the token
     * against the server in the background (one GET /me). Only a
     * CONFIRMED 401 signs out proactively — validateCloudSession
     * keeps the session on any transport failure — and the decision
     * is then re-run (guards re-checked, login shown only if the
     * user is still on the plain boot Home). The WebView boots to
     * Home underneath either way; an expired token now bounces to
     * login at boot instead of mid-session on the first sync call. */
    private fun decideBootLogin() {
        if (!::zaynEngine.isInitialized || !::composeAccountView.isInitialized) return
        if (accountViewModel == null) return
        if (bootLoginActive) return
        if (composeAccountDetourActive) return
        if (composeAccountView.visibility == View.VISIBLE) return
        val signedIn = try { zaynEngine.cloudSignedIn() } catch (e: Exception) { false }
        if (!signedIn) {
            showNativeLogin()
            return
        }
        engineScope.launch {
            val valid = try { zaynEngine.validateCloudSession() } catch (e: Exception) { true }
            if (!valid) runOnUiThread { decideBootLogin() }
        }
    }

    /** Shows an Account destination natively (hides WebView + Compose Home/Browse). */
    private fun showAccountView(dest: AccountDestination) {
        if (!composeAccountSettingsEnabled || !::composeAccountView.isInitialized) return
        composeAccountDetourActive = false
        if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
        if (::composeBrowseView.isInitialized) composeBrowseView.visibility = View.GONE
        if (::composeProvidersView.isInitialized) composeProvidersView.visibility = View.GONE
        webView.visibility = View.GONE
        composeAccountView.visibility = View.VISIBLE
        accountViewModel?.navigateTo(dest)
    }

    /** Account -> WebView detour (Player / Providers page / Home). */
    private fun showAccountDetour() {
        runOnUiThread {
            composeAccountDetourActive = true
            if (::composeAccountView.isInitialized) composeAccountView.visibility = View.GONE
            webView.visibility = View.VISIBLE
        }
    }

    /** Account dock Home: Compose Home when it is on, else the WebView Home. */
    private fun showComposeHomeFromAccount() {
        runOnUiThread {
            // (Phase 5A) Sign-in completed: the boot login ends here.
            bootLoginActive = false
            accountViewModel?.bootLoginMode = false
            if (composeHomeEnabled && ::composeHomeView.isInitialized) {
                composeAccountDetourActive = false
                composeDetourActive = false
                webView.visibility = View.GONE
                if (::composeBrowseView.isInitialized) composeBrowseView.visibility = View.GONE
                if (::composeProvidersView.isInitialized) composeProvidersView.visibility = View.GONE
                composeAccountView.visibility = View.GONE
                composeHomeView.visibility = View.VISIBLE
                readSavedProvider(allowOverride = true)
                homeViewModel?.onReturnedToHome()
            } else {
                showAccountDetour()
                evalSeam(
                    "window.ZaynApp && window.ZaynApp.goCompose ? " +
                        "window.ZaynApp.goCompose(\"home\") : false",
                )
                // (combined fix) Re-trigger home title enrichment now the
                // WebView is visible again: the first pass ran while the
                // WebView was GONE under the login overlay (empty visible
                // set, pass consumed) and go('home') sets scrollTop=0 —
                // already 0 — so no scroll event fires to re-trigger it.
                // Without this, titles stay blank until the first scroll.
                // Safe no-op when home is not on screen (JS contract).
                evalSeam("if(window.zpRetriggerHomeEnrichment){window.zpRetriggerHomeEnrichment()}")
            }
        }
    }

    /** Restores Compose Account after a WebView detour (called from go() for settings|downloads). */
    private fun restoreComposeAccount(route: String) {
        if (!composeAccountSettingsEnabled || !composeAccountDetourActive) return
        if (!::composeAccountView.isInitialized) return
        composeAccountDetourActive = false
        composeDetourActive = false
        composeBrowseDetourActive = false
        composeProvidersDetourActive = false
        webView.visibility = View.GONE
        if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
        if (::composeBrowseView.isInitialized) composeBrowseView.visibility = View.GONE
        if (::composeProvidersView.isInitialized) composeProvidersView.visibility = View.GONE
        composeAccountView.visibility = View.VISIBLE
        val dest: AccountDestination? = when (route) {
            "settings" -> accountViewModel?.uiState?.value?.backStack
                ?.lastOrNull { it is AccountDestination.SettingsHub || it is AccountDestination.SettingsPage || it is AccountDestination.Profile || it is AccountDestination.Backup || it is AccountDestination.Restore || it is AccountDestination.Updater }
                ?: AccountDestination.SettingsHub
            "downloads" -> AccountDestination.Downloads
            else -> null
        }
        if (dest != null) accountViewModel?.navigateTo(dest)
    }

    /**
     * (Phase 4 native Providers) Navigation seam: Compose Providers taps
     * navigate only to Home / Settings — both natively when their flags
     * are on, else through the WebView seam. Providers never launches
     * the player and never opens a WebView screen directly.
     */
    private fun onComposeProvidersNavigate(nav: ProvidersNav) {
        // (audit P1 #17 / W7-1) Same hop as the Browse seam: the
        // Providers detour helpers touch views (showProvidersDetour /
        // showComposeHomeFromProviders / showComposeSettingsFromProviders)
        // and must never run on a ViewModel IO thread. The
        // ProvidersViewModel goHome/goSettings are plain main-thread
        // functions today, but the hop here makes the seam safe for
        // any caller, present or future.
        runOnUiThread {
            when (nav) {
                is ProvidersNav.Go -> when (nav.route) {
                    "home" -> showComposeHomeFromProviders()
                    "settings" -> showComposeSettingsFromProviders()
                    else -> Unit
                }
            }
        }
    }

    /** Shows a Providers destination natively (hides WebView + Home/Browse/Account). */
    private fun showProvidersView(dest: ProvidersDestination) {
        if (!composeProvidersEnabled || !::composeProvidersView.isInitialized) return
        composeProvidersDetourActive = false
        if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
        if (::composeBrowseView.isInitialized) composeBrowseView.visibility = View.GONE
        if (::composeAccountView.isInitialized) composeAccountView.visibility = View.GONE
        webView.visibility = View.GONE
        composeProvidersView.visibility = View.VISIBLE
        providersViewModel?.navigateTo(dest)
    }

    /** Providers -> WebView detour (Home / Settings when those flags are off). */
    private fun showProvidersDetour() {
        composeProvidersDetourActive = true
        if (::composeProvidersView.isInitialized) composeProvidersView.visibility = View.GONE
        webView.visibility = View.VISIBLE
    }

    /** Providers dock Home: Compose Home when it is on, else the WebView Home. */
    private fun showComposeHomeFromProviders() {
        if (composeHomeEnabled && ::composeHomeView.isInitialized) {
            composeProvidersDetourActive = false
            composeDetourActive = false
            webView.visibility = View.GONE
            if (::composeBrowseView.isInitialized) composeBrowseView.visibility = View.GONE
            if (::composeAccountView.isInitialized) composeAccountView.visibility = View.GONE
            composeProvidersView.visibility = View.GONE
            composeHomeView.visibility = View.VISIBLE
            readSavedProvider(allowOverride = true)
            homeViewModel?.onReturnedToHome()
        } else {
            showProvidersDetour()
            evalSeam(
                "window.ZaynApp && window.ZaynApp.goCompose ? " +
                    "window.ZaynApp.goCompose(\"home\") : false",
            )
        }
    }

    /** Providers back to Settings: native Account hub when it is on, else the WebView Settings. */
    private fun showComposeSettingsFromProviders() {
        if (composeAccountSettingsEnabled && ::composeAccountView.isInitialized) {
            composeProvidersDetourActive = false
            showAccountView(AccountDestination.SettingsHub)
        } else {
            showProvidersDetour()
            showWebViewGo("settings")
        }
    }

    /** Restores Compose Providers after a WebView detour (called from ZP_openSettings('g-provider')). */
    private fun restoreComposeProviders() {
        if (!composeProvidersEnabled || !composeProvidersDetourActive) return
        if (!::composeProvidersView.isInitialized) return
        composeProvidersDetourActive = false
        composeDetourActive = false
        composeBrowseDetourActive = false
        composeAccountDetourActive = false
        webView.visibility = View.GONE
        if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
        if (::composeBrowseView.isInitialized) composeBrowseView.visibility = View.GONE
        if (::composeAccountView.isInitialized) composeAccountView.visibility = View.GONE
        composeProvidersView.visibility = View.VISIBLE
        // The ViewModel back stack already holds the destination; just
        // re-enter it so a Repo detail re-loads its providers if needed.
        providersViewModel?.uiState?.value?.backStack?.lastOrNull()?.let { dest ->
            if (dest is ProvidersDestination.RepoDetail) providersViewModel?.ensureRepoLoaded(dest.repoId)
        }
    }

    /** (Phase 3) Downscale a picked profile photo to the same shape as
     * zpDownscalePhoto (HTML:8629): max ~256 px JPEG data URL, tried at
     * qualities 0.85 / 0.7 / 0.6, must fit in 200,000 chars
     * (audit §4.4). Null when undecodable (stages nothing, like
     * zpProfileCropStage, HTML:14136-14150). */
    private fun downscaleProfilePhoto(uri: android.net.Uri): String? {
        return try {
            val bytes = contentResolver.openInputStream(uri)?.readBytes() ?: return null
            val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val scale = 256f / maxOf(bmp.width, bmp.height).toFloat()
            val w = maxOf(1, (bmp.width * scale).toInt())
            val h = maxOf(1, (bmp.height * scale).toInt())
            val small = android.graphics.Bitmap.createScaledBitmap(bmp, w, h, true)
            for (q in listOf(85, 70, 60)) {
                val out = java.io.ByteArrayOutputStream()
                small.compress(android.graphics.Bitmap.CompressFormat.JPEG, q, out)
                val dataUrl = "data:image/jpeg;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
                if (dataUrl.length <= 200_000) return dataUrl
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    /**
     * (Phase 2 native Browse) Navigation seam: Compose Browse taps navigate
     * into the EXISTING WebView screens only for Player / Settings /
     * Downloads / Home. Play goes through the existing openComposePlayer
     * seam (audit §8) — never a second play path. Episode taps pre-seed
     * the JS globals pendingEpData/pendingEpKey in the SAME evaluate call
     * as openComposePlayer, so the episode data cannot race the open.
     */
    private fun onComposeBrowseNavigate(nav: BrowseNav) {
        // (audit P1 #17 / W7-1) Hop to the main thread at the seam:
        // BrowseViewModel.playTrailer() / playFromBeginning() launch
        // on Dispatchers.IO and call onNavigate from there, and
        // showBrowseDetour() sets view visibility + evaluateJavascript
        // (both main-thread-only) with no hop — a
        // CalledFromWrongThreadException out of the IO launch. The
        // hop lives HERE (one layer, not both) so ALL callers are
        // safe, including the main-thread ones (runOnUiThread posts).
        // Same class as the already-fixed Account ReloadApp /
        // SetThemePref hop. showBrowsePlayer / showBrowseCwPlayer /
        // showComposeHomeFromBrowse are only reached via this seam.
        runOnUiThread {
            when (nav) {
                is BrowseNav.Play -> showBrowsePlayer(nav.item, nav.resumeSec, nav.episodeData, nav.episodeKey)
                is BrowseNav.PlayCw -> showBrowseCwPlayer(nav.entry)
                is BrowseNav.Go -> when (nav.route) {
                    "home" -> showComposeHomeFromBrowse()
                    "settings", "downloads" -> {
                        // (Phase 3) With composeAccountSettings ON, Settings /
                        // Downloads open natively instead of through the WebView.
                        if (composeAccountSettingsEnabled) {
                            showAccountView(if (nav.route == "settings") AccountDestination.SettingsHub else AccountDestination.Downloads)
                        } else {
                            showBrowseDetour()
                            showWebViewGo(nav.route)
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    /** Shows a Browse destination natively (hides WebView + Compose Home). */
    private fun showBrowseView(dest: BrowseDestination) {
        if (!composeBrowseEnabled || !::composeBrowseView.isInitialized) return
        composeBrowseDetourActive = false
        if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
        if (::composeProvidersView.isInitialized) composeProvidersView.visibility = View.GONE
        webView.visibility = View.GONE
        composeBrowseView.visibility = View.VISIBLE
        browseViewModel?.navigateTo(dest)
    }

    /** Browse → WebView detour (Player / Settings / Downloads). */
    private fun showBrowseDetour() {
        composeBrowseDetourActive = true
        if (::composeBrowseView.isInitialized) composeBrowseView.visibility = View.GONE
        webView.visibility = View.VISIBLE
    }

    /** Browse dock Home: Compose Home when it is on, else the WebView Home. */
    private fun showComposeHomeFromBrowse() {
        if (composeHomeEnabled && ::composeHomeView.isInitialized) {
            composeBrowseDetourActive = false
            composeDetourActive = false
            webView.visibility = View.GONE
            composeBrowseView.visibility = View.GONE
            if (::composeProvidersView.isInitialized) composeProvidersView.visibility = View.GONE
            composeHomeView.visibility = View.VISIBLE
            readSavedProvider(allowOverride = true)
            homeViewModel?.onReturnedToHome()
        } else {
            showBrowseDetour()
            evalSeam(
                "window.ZaynApp && window.ZaynApp.goCompose ? " +
                    "window.ZaynApp.goCompose(\"home\") : false",
            )
        }
    }

    private fun showBrowsePlayer(item: app.netlify.zaynplay.ui.home.HomeItem, resumeSec: Int, episodeData: String?, episodeKey: String) {
        showBrowseDetour()
        // Episode data is consumed one-shot by playParamsFor (HTML :9896);
        // it must be set before openPlayer runs — same JS evaluation.
        val prefix = if (episodeData != null) {
            "pendingEpData=${JSONObject.quote(episodeData)}; pendingEpKey=${JSONObject.quote(episodeKey)}; "
        } else ""
        val js = prefix + "window.ZaynApp && window.ZaynApp.openComposePlayer ? " +
            "window.ZaynApp.openComposePlayer(" +
            "${JSONObject.quote(item.id)}, ${JSONObject.quote(item.title)}, " +
            "${JSONObject.quote(item.url)}, ${JSONObject.quote(item.apiName)}, " +
            "${JSONObject.quote(item.type)}, ${JSONObject.quote(item.poster)}, " +
            "${JSONObject.quote(item.year)}, ${item.rating?.toString() ?: "null"}, " +
            "${JSONObject.quote(item.providerName)}, ${JSONObject.quote(item.mainUrl)}, $resumeSec) : false"
        evalSeam(js)
    }

    private fun showBrowseCwPlayer(entry: app.netlify.zaynplay.ui.home.CwEntry) {
        showBrowseDetour()
        val id = "cw-${entry.base}"
        val js = "window.ZaynApp && window.ZaynApp.openComposePlayer ? " +
            "window.ZaynApp.openComposePlayer(" +
            "${JSONObject.quote(id)}, ${JSONObject.quote(entry.title)}, " +
            "${JSONObject.quote(entry.url)}, ${JSONObject.quote(entry.providerName)}, " +
            "\"\", \"\", \"\", null, " +
            "${JSONObject.quote(entry.providerName)}, \"\", ${entry.posSec}) : false"
        evalSeam(js)
    }

    /** Restores Compose Browse after a WebView detour (called from go() for a Browse route). */
    private fun restoreComposeBrowse(route: String) {
        if (!composeBrowseEnabled || !composeBrowseDetourActive) return
        if (!::composeBrowseView.isInitialized) return
        composeBrowseDetourActive = false
        composeDetourActive = false
        composeProvidersDetourActive = false
        webView.visibility = View.GONE
        if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
        if (::composeProvidersView.isInitialized) composeProvidersView.visibility = View.GONE
        composeBrowseView.visibility = View.VISIBLE
        // The user may have switched tabs in the WebView during the detour.
        readSavedProvider(allowOverride = true)
        val dest: BrowseDestination? = when (route) {
            "search" -> BrowseDestination.Search
            "psearch" -> BrowseDestination.ProviderSearch
            "library" -> BrowseDestination.Library
            // List/Details restore to the matching stack entry, if any;
            // otherwise stay on the current Browse screen.
            "list" -> browseViewModel?.uiState?.value?.backStack?.lastOrNull { it is BrowseDestination.List }
            "details" -> browseViewModel?.uiState?.value?.backStack?.lastOrNull { it is BrowseDestination.Details }
            else -> null
        }
        if (dest != null) browseViewModel?.navigateTo(dest)
    }

    /**
     * (Phase 1 native Home) Navigation seam: Compose Home taps navigate
     * into the EXISTING WebView screens. The WebView is shown again and
     * the page's JS seam (window.ZaynApp.openCompose* / goCompose) does
     * the routing — Compose never re-implements the JS router.
     */
    private fun onComposeNavigate(nav: HomeNav) {
        // (Phase 2 native Browse) While composeBrowse is ON, Browse
        // destinations open natively instead of through the WebView seam —
        // Browse Details is the only details opener (double-fetch rule).
        if (composeBrowseEnabled) {
            when (nav) {
                is HomeNav.Details -> {
                    showBrowseView(BrowseDestination.Details(nav.item))
                    return
                }
                is HomeNav.SeeAll -> {
                    val key = homeViewModel?.uiState?.value?.selectedKey ?: ""
                    val idx = nav.kind.toIntOrNull() ?: -1
                    showBrowseView(BrowseDestination.List(nav.kind, key, idx))
                    return
                }
                is HomeNav.Go -> when (nav.route) {
                    "search" -> {
                        showBrowseView(BrowseDestination.Search)
                        return
                    }
                    "psearch" -> {
                        showBrowseView(BrowseDestination.ProviderSearch)
                        return
                    }
                    "library" -> {
                        showBrowseView(BrowseDestination.Library)
                        return
                    }
                }
                else -> Unit
            }
        }
        // (Phase 3) With composeAccountSettings ON, Settings / Downloads
        // open natively instead of through the WebView seam.
        if (composeAccountSettingsEnabled && nav is HomeNav.Go &&
            (nav.route == "settings" || nav.route == "downloads")
        ) {
            showAccountView(if (nav.route == "settings") AccountDestination.SettingsHub else AccountDestination.Downloads)
            return
        }
        when (nav) {
            is HomeNav.Details -> showWebViewDetails(nav.item)
            is HomeNav.Play -> showWebViewPlayer(nav.item, nav.resumeSec)
            is HomeNav.PlayCw -> showWebViewCwPlayer(nav.entry)
            is HomeNav.SeeAll -> showWebViewList(nav.kind)
            is HomeNav.Go -> showWebViewGo(nav.route)
        }
    }

    private fun showWebView() {
        composeDetourActive = true
        // (Phase 3) Guard: composeHomeView is lateinit and exists only
        // when the composeHome flag is on — an Account/Browse detour
        // with Home OFF used to crash here on the unguarded access.
        if (::composeHomeView.isInitialized) composeHomeView.visibility = View.GONE
        webView.visibility = View.VISIBLE
    }

    private fun evalSeam(js: String) {
        if (::webView.isInitialized) webView.evaluateJavascript(js, null)
    }

    private fun showWebViewDetails(item: app.netlify.zaynplay.ui.home.HomeItem) {
        showWebView()
        val js = "window.ZaynApp && window.ZaynApp.openComposeTitle ? " +
            "window.ZaynApp.openComposeTitle(" +
            "${JSONObject.quote(item.id)}, ${JSONObject.quote(item.title)}, " +
            "${JSONObject.quote(item.url)}, ${JSONObject.quote(item.apiName)}, " +
            "${JSONObject.quote(item.type)}, ${JSONObject.quote(item.poster)}, " +
            "${JSONObject.quote(item.year)}, ${item.rating?.toString() ?: "null"}, " +
            "${JSONObject.quote(item.providerName)}, ${JSONObject.quote(item.mainUrl)}) : false"
        evalSeam(js)
    }

    private fun showWebViewPlayer(item: app.netlify.zaynplay.ui.home.HomeItem, resumeSec: Int) {
        showWebView()
        val js = "window.ZaynApp && window.ZaynApp.openComposePlayer ? " +
            "window.ZaynApp.openComposePlayer(" +
            "${JSONObject.quote(item.id)}, ${JSONObject.quote(item.title)}, " +
            "${JSONObject.quote(item.url)}, ${JSONObject.quote(item.apiName)}, " +
            "${JSONObject.quote(item.type)}, ${JSONObject.quote(item.poster)}, " +
            "${JSONObject.quote(item.year)}, ${item.rating?.toString() ?: "null"}, " +
            "${JSONObject.quote(item.providerName)}, ${JSONObject.quote(item.mainUrl)}, $resumeSec) : false"
        evalSeam(js)
    }

    private fun showWebViewCwPlayer(entry: app.netlify.zaynplay.ui.home.CwEntry) {
        showWebView()
        val id = "cw-${entry.base}"
        val js = "window.ZaynApp && window.ZaynApp.openComposePlayer ? " +
            "window.ZaynApp.openComposePlayer(" +
            "${JSONObject.quote(id)}, ${JSONObject.quote(entry.title)}, " +
            "${JSONObject.quote(entry.url)}, ${JSONObject.quote(entry.providerName)}, " +
            "\"\", \"\", \"\", null, " +
            "${JSONObject.quote(entry.providerName)}, \"\", ${entry.posSec}) : false"
        evalSeam(js)
    }

    private fun showWebViewList(kind: String) {
        showWebView()
        val key = homeViewModel?.uiState?.value?.selectedKey ?: ""
        val js = "window.ZaynApp && window.ZaynApp.openComposeList ? " +
            "window.ZaynApp.openComposeList(${JSONObject.quote(kind)}, ${JSONObject.quote(key)}) : false"
        evalSeam(js)
    }

    private fun showWebViewGo(route: String) {
        showWebView()
        val js = "window.ZaynApp && window.ZaynApp.goCompose ? " +
            "window.ZaynApp.goCompose(${JSONObject.quote(route)}) : false"
        evalSeam(js)
    }

    /** Restores Compose Home after a WebView detour (called from go('home')). */
    private fun restoreComposeHome() {
        if (!composeHomeEnabled || !composeDetourActive) return
        if (!::composeHomeView.isInitialized) return
        composeDetourActive = false
        composeBrowseDetourActive = false
        composeProvidersDetourActive = false
        webView.visibility = View.GONE
        if (::composeProvidersView.isInitialized) composeProvidersView.visibility = View.GONE
        composeHomeView.visibility = View.VISIBLE
        // D5: re-read the saved provider before the refresh (the user may
        // have switched tabs in the WebView during the detour).
        readSavedProvider(allowOverride = true)
        homeViewModel?.onReturnedToHome()
    }

    /** D5: reads the saved provider (`zayn-provider` in WebView localStorage)
     * and hands it to the ViewModel. `allowOverride` is true only on the
     * restore path — a user's explicit Compose choice wins otherwise. */
    private fun readSavedProvider(allowOverride: Boolean = false) {
        if ((!composeHomeEnabled && !composeBrowseEnabled) || !::webView.isInitialized) return
        webView.evaluateJavascript("localStorage.getItem('zayn-provider')") { result ->
            val key = result?.trim()?.removeSurrounding("\"")
                ?.takeIf { it.isNotBlank() && it != "null" }
            if (key != null) {
                homeViewModel?.applySavedProvider(key, allowOverride)
                browseViewModel?.applySavedProvider(key, allowOverride)
            }
        }
    }

    /**
     * (Phase 2 native Browse) Healed-titles bridge (Q4(i)): the store lives
     * in WebView localStorage (`zayn-healed-titles`, key `prov|url`, max
     * 500) — the same evaluateJavascript trick readSavedProvider uses for
     * `zayn-provider`. No schema change, no native store. Reads unwrap the
     * JSON-quoted evaluateJavascript result; writes merge in JS (never a
     * blank heal over a real value, oldest evicted by `at` past 500).
     */
    private val healedTitlesBridge = object : HealedTitlesBridge {
        override suspend fun readAll(): JSONObject? = suspendCancellableCoroutine { cont ->
            if (!::webView.isInitialized) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            webView.evaluateJavascript("localStorage.getItem('zayn-healed-titles')") { result ->
                try {
                    if (result == null || result == "null" || result.isBlank()) {
                        cont.resume(null)
                        return@evaluateJavascript
                    }
                    val unwrapped = JSONObject("{\"v\":$result}").optString("v", "")
                    if (unwrapped.isBlank()) {
                        cont.resume(null)
                        return@evaluateJavascript
                    }
                    cont.resume(JSONObject(unwrapped))
                } catch (e: Exception) {
                    cont.resume(null)
                }
            }
        }

        override fun write(provider: String, url: String, title: String, syn: String, type: String) {
            if (!::webView.isInitialized) return
            val js = "(function(){try{" +
                "var raw=localStorage.getItem('zayn-healed-titles');var m=raw?JSON.parse(raw):{};" +
                "var k=${JSONObject.quote(provider)}+'|'+${JSONObject.quote(url)};" +
                "var prev=m[k]||{};" +
                "var t=${JSONObject.quote(title)}||prev.t||'';" +
                "var s=${JSONObject.quote(syn)}||prev.s||'';" +
                "var ty=${JSONObject.quote(type)}||prev.ty||'';" +
                "if(!t&&!s&&!ty)return;" +
                "m[k]={t:t,s:s,ty:ty,at:Date.now()};" +
                "var keys=Object.keys(m);" +
                "if(keys.length>500){keys.sort(function(a,b){return (m[a].at||0)-(m[b].at||0);});" +
                "for(var i=0;i<keys.length-500;i++)delete m[keys[i]];}" +
                "localStorage.setItem('zayn-healed-titles',JSON.stringify(m));" +
                "}catch(e){}})();"
            webView.evaluateJavascript(js, null)
        }
    }

    /**
     * Keeps the hidden WebView's JS Home state in sync with Compose tab
     * switches: the page re-renders the provider (feed < 5 min old paints
     * from cache, no network), so its TITLES / currentProvider stay
     * correct for the psearch and list seams. Fire-and-forget; a
     * not-yet-loaded page simply ignores the call.
     */
    private fun syncJsProvider(key: String) {
        if (!composeHomeEnabled) return
        if (!::webView.isInitialized) return
        webView.evaluateJavascript(
            "window.ZaynApp && window.ZaynApp.setComposeProvider ? " +
                "window.ZaynApp.setComposeProvider(${JSONObject.quote(key)}) : false",
            null,
        )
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
            if (raw != null) JSONObject(raw).optString("v", "auto") else "auto"
        } catch (e: Exception) {
            "auto"
        }
        if (layout == "phone" || layout == "tablet" || layout == "tv") return layout
        val uiMode = (getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType
        if (uiMode == Configuration.UI_MODE_TYPE_TELEVISION) return "tv"
        return if (resources.configuration.smallestScreenWidthDp >= 600) "tablet" else "phone"
    }

}
