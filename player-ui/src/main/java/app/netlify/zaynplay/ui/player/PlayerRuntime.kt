package app.netlify.zaynplay.ui.player

import app.netlify.zaynplay.ui.home.ZaynI18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt
import app.netlify.zaynplay.ui.home.str

/**
 * (Phase 5B native Player) The Zayn player runtime: UI state + actions for
 * the native player, in the shape of Nuvio's PlayerScreenRuntime
 * (PlayerScreenRuntimeState.kt) but bound to Zayn's UNCHANGED engine
 * through PlayerEngine (ZaynEngine.call). It replaces Nuvio's
 * PlayerScreenRuntime{State,Effects,PlaybackActions,GestureActions,
 * TrackActions,SubtitleActions,SourceActions,Chapters} + Party/P2P/server/
 * usenet/Trakt/auto-sync parts, which have no Zayn equivalent and are
 * NOT ported (see the port report).
 *
 * Behaviour kept verbatim from Nuvio (file:line in the report):
 * - controls auto-hide 3,500 ms while playing (Effects.kt:523)
 * - locked overlay 2,000 ms (PlayerScreenSupport.kt)
 * - pause overlay after 5,000 ms paused (Effects.kt:544)
 * - gesture feedback 900 ms (GestureActions.kt showGestureFeedback)
 * - double-tap seek ±10 s, accumulating, reset after 800 ms
 *   (GestureActions.kt handleDoubleTapSeek)
 * - speed cycle [1, 1.25, 1.5, 2] (GestureActions.kt cyclePlaybackSpeed)
 * - resize cycle Fit → Fill → Zoom (Layout.kt next())
 * - brightness left of 40% / volume right of 60% (SurfaceGestures.kt)
 * - gesture indicator SAME side as the swipe: brightness LEFT, volume
 *   RIGHT (PlayerGestureOverlay.kt) — user-confirmed 2026-12-01 ~22:35
 *   IST ("Nuvio-র মতোই থাকুক"); the old opposite-side rule stays true
 *   ONLY for the (removed) WebView player.
 * - hold-to-speed long-press at 2x (GestureActions.kt activateHoldToSpeed;
 *   Nuvio's holdToSpeedValue setting defaults to 2x — Zayn has no such
 *   setting, so 2x is the fixed value)
 * - keyboard: Space toggle, ←/→ seek ±10 s, ↑/↓ volume ±1/15
 *   (PlayerScreenRuntimeUi.kt onKeyEvent)
 */
internal class ZaynPlayerRuntime(
    // (v2.1.54) var, not val: the ViewModel survives activity
    // recreate (night-mode flip) while a new activity builds a new
    // engine and releases the old player. A captured old engine
    // made every drag/option call silently no-op on the released
    // player while video played through the new engine.
    private var engine: PlayerEngine,
    private val scope: CoroutineScope,
) {
    fun updateEngine(newEngine: PlayerEngine) { engine = newEngine }

    // ---- Playback snapshot (from the engine playerState event) ----
    var snapshot by mutableStateOf(PlayerPlaybackSnapshot())
    var isEnded by mutableStateOf(false)
    var qualityLabel by mutableStateOf("")
    var sourceLabel by mutableStateOf("")
    var audioLang by mutableStateOf<String?>(null)
    var errorMessage by mutableStateOf<String?>(null)
    // (v2.1.43 audit) True only after the engine's real final-failure
    // event (playerError) for THIS play. A control reply / snapshot
    // carrying an error marker is NOT by itself proof of a dead
    // session: seek/resume tapped while a play is still resolving
    // (no media loaded yet) used to come back as playback_error and
    // paint the "Playback error" overlay over the loading screen.
    private var deadSessionLatched = false
    // (v2.1.29 seek-error) App language for the error reason text,
    // loaded with the other player settings (loadPlayerSettings).
    var isBengaliUi by mutableStateOf(false)
    var initialLoadCompleted by mutableStateOf(false)
    // (v2.2.1 opening handoff, owner order) The server-loading
    // screen owns the whole start: the player interface opens
    // only when the video is DIRECTLY playing, with no second
    // loading spinner on the player. First frame alone is not
    // enough (the old gate lifted on first frame OR playing,
    // then the controls showed their buffering spinner while
    // playback caught up), and playing alone is not enough
    // either (audio pipeline running, no frame yet). Both real
    // signals are required; see completeInitialLoadIfReady().
    private var firstFrameReceived = false
    // (v2.2.7, removed v2.6.1) Advancing-position tracking.
    // It used to set firstFrameReceived after two advancing
    // snapshots as a missed-event fallback — but an audio-only
    // stream (position advancing, no video frame ever) lifted
    // the opening gate onto a black screen and hid the failure
    // the audio-no-video recovery exists to fix. The gate now
    // lifts only on the real playerFirstFrame event; a stream
    // that never renders a frame stays on the opening screen
    // until the bounded engine recovery/error surfaces.
    private var advancingSnapshots = 0
    private var lastPlayingPosMs = -1L
    // (v2.1.41 Glass Ring loading) Real opening progress 0f..1f for
    // the loading ring: advanced ONLY by real engine milestones
    // (player open -> buffering -> tracks known -> buffered ahead ->
    // playing -> first frame = 100%), never by a timer. The overlay
    // animates smoothly between milestones but never past one.
    var openingProgress by mutableStateOf(0.01f)
    // (v2.1.83) True once the loading ring has visibly counted
    // to 100%; the overlay lifts only then, even though the
    // first frame may already be playing behind it.
    var openingAnimationCompleted by mutableStateOf(false)
    // (v2.1.91) Play-session counter for the loading ring: bumped
    // on every genuinely new play / retry so the overlay's shown
    // percent restarts at 1% instead of inheriting the previous
    // play's value (direct-90% report).
    var openingSession by mutableStateOf(0)
    // Phase 1: true only while player stage is shown; gates the
    // opening overlay frame loop so it cannot run hidden pre-play.
    var stageVisible by mutableStateOf(false)

    // ---- Metadata (set by MainActivity from the played item) ----
    var title by mutableStateOf("")
    var streamTitle by mutableStateOf("")
    var providerName by mutableStateOf("")
    var seasonNumber by mutableStateOf<Int?>(null)
    var episodeNumber by mutableStateOf<Int?>(null)
    var episodeTitle by mutableStateOf<String?>(null)
    var releaseInfo by mutableStateOf<String?>(null)
    var artworkUrl by mutableStateOf<String?>(null)
    var isSeries by mutableStateOf(false)

    // ---- Controls / lock / scrub ----
    var controlsVisible by mutableStateOf(true)
    var controlsActivityTick by mutableStateOf(0)
    var showRemainingTime by mutableStateOf(false)
    var playerControlsLocked by mutableStateOf(false)
    var lockedOverlayVisible by mutableStateOf(false)
    var isScrubbingTimeline by mutableStateOf(false)
    var scrubbingPositionMs by mutableStateOf<Long?>(null)
    var pausedOverlayVisible by mutableStateOf(false)

    // ---- Gestures ----
    var gestureFeedback by mutableStateOf<GestureFeedbackState?>(null)
    var liveGestureFeedback by mutableStateOf<GestureFeedbackState?>(null)
    var renderedGestureFeedback by mutableStateOf<GestureFeedbackState?>(null)
    // (v2.6.5 playback) Wiring the controller also wires its
    // volume-boost reports (>100% swipe) to the engine gain.
    var gestureController: PlayerGestureController? = null
        set(value) {
            field = value
            value?.onVolumeBoostChanged = { boost -> sendVolumeBoost(boost) }
        }
    private var lastBoostSentMs = 0L
    private var pendingBoost: Float? = null
    private var boostSendJob: Job? = null

    /** (v2.6.5 playback) Throttled boost send (a swipe fires per
     *  move event): at most one bridge call per 50 ms, and the
     *  final resting value is always delivered. */
    private fun sendVolumeBoost(boost: Float) {
        pendingBoost = boost
        val now = System.currentTimeMillis()
        if (now - lastBoostSentMs >= 50L) {
            lastBoostSentMs = now
            pendingBoost = null
            engineCall("volumeBoost", boost.toDouble())
            return
        }
        if (boostSendJob?.isActive == true) return
        boostSendJob = scope.launch {
            delay(60)
            pendingBoost?.let { latest ->
                pendingBoost = null
                lastBoostSentMs = System.currentTimeMillis()
                engineCall("volumeBoost", latest.toDouble())
            }
        }
    }
    var isHoldToSpeedGestureActive by mutableStateOf(false)
    private var speedBoostRestoreSpeed: Float? = null
    private var accumulatedSeekState by mutableStateOf<PlayerAccumulatedSeekState?>(null)
    private var gestureMessageJob: Job? = null
    private var accumulatedSeekResetJob: Job? = null

    // ---- Player settings (v2.1.27 Fix 6) ----
    // The Settings → Playback → Gestures toggles + seek amount, and
    // the saved aspect ratio, were stored but NEVER read: the player
    // ran with every gesture always on and double-tap seek fixed at
    // 10 s, and the resize button never saved its mode (the engine
    // already defaults to Fill while this runtime started at Fit).
    // Loaded from the engine (`settingsGet`) on every new play mount
    // (onStageVisible), so a change in Settings takes effect on the
    // next play. Until the load lands the defaults below apply
    // (gestures on, 10 s — the previous behaviour).
    var swipeSeekEnabled by mutableStateOf(true)
    var swipeBVEnabled by mutableStateOf(true)
    var doubleTapSeekEnabled by mutableStateOf(true)
    var doubleTapPauseEnabled by mutableStateOf(false)
    var holdToSpeedEnabled by mutableStateOf(true)
    var doubleTapSeekStepMs by mutableStateOf(PlayerDoubleTapSeekStepMs)

    // (showInfo wiring) Settings → Playback → "Show info": whether the
    // Stream Info action (the video-info overlay) is offered in the
    // player. Loaded with the other player settings below; default true.
    var showVideoInfo by mutableStateOf(true)

    /** (v2.1.27 Fix 6) The drag-gesture controller: null while
     *  "Swipe brightness/volume" is off, so a vertical side drag
     *  cannot change brightness/volume at all (the drag modifier
     *  needs a non-null controller to enter those modes). The
     *  controls' brightness/volume SLIDERS keep the real controller
     *  (ZaynPlayerScreen passes gestureController to the shell) —
     *  only the swipe is gated. */
    val dragGestureController: PlayerGestureController?
        get() = if (swipeBVEnabled) gestureController else null

    // ---- Resize / speed ----
    var resizeMode by mutableStateOf(PlayerResizeMode.Fit)

    // Portrait video defaults to Fit on EVERY open / episode
    // switch, whatever the saved (landscape) aspect setting or
    // the previous video's mode was: onStageVisible arms a
    // one-shot for that mount, and the first valid
    // rotation-corrected display size of the NEW engine play
    // (playGeneration moved past the arm-time baseline, so the
    // previous episode's stale snapshots during resolve never
    // consume it) forces Fit + pinch zoom 1 + the Fit label
    // when height > width. The saved setting is NOT rewritten,
    // so a later landscape video restores it as before.
    // Landscape/square consume the one-shot and change nothing.
    // Same-video server/quality/retry never re-arm (no
    // onStageVisible on those paths), and an explicit resize
    // tap / pinch before the size lands cancels the one-shot,
    // so the user's explicit choice is never reset.
    private var playMountGeneration = 0
    private var portraitFitArmGeneration = -1
    private var portraitFitArmBaselinePlayGeneration = -1
    private var portraitFitForcedGeneration = -1
    private var explicitAspectGeneration = -1
    /** Wall time of the last engine snapshot: a download open
     *  starts playback BEFORE the stage mounts, so its playing
     *  snapshots are already arriving (1 s ticker) at mount; a
     *  stale snapshot from an exited play is not recent. */
    private var lastSnapshotAtMs = 0L

    // (v2.1.53 pinch zoom) Two-finger pinch factor (1 = aspect mode
    // as-is, up to 3x). Proven missing before: no transform gesture
    // existed, so pinch fell into the single-finger drag and zoom
    // never moved. Reset on a new play and by the resize button.
    var pinchZoom by mutableStateOf(1f)
    private var lastPinchZoomSentMs = 0L

    /** Apply a pinch step (multiplicative) and push the absolute
     *  factor to the engine, throttled so a fast pinch does not
     *  flood the bridge; the final factor is always sent by
     *  [commitPinchZoom] when the fingers lift. */
    fun onPinchZoom(factorDelta: Float) {
        if (playerControlsLocked) return
        // An explicit pinch before the portrait-Fit one-shot
        // lands is the user's choice for this video: cancel the
        // one-shot so it cannot reset the zoom under them.
        portraitFitArmGeneration = -1
        val next = (pinchZoom * factorDelta).coerceIn(1f, 3f)
        if (next == pinchZoom) return
        pinchZoom = next
        liveGestureFeedback = GestureFeedbackState(
            message = "${(next * 100f).roundToInt()}%",
            icon = GestureFeedbackIcon.Speed,
        )
        val now = System.currentTimeMillis()
        if (now - lastPinchZoomSentMs >= 50L) {
            lastPinchZoomSentMs = now
            sendPinchZoom()
        }
    }

    fun commitPinchZoom() {
        lastPinchZoomSentMs = System.currentTimeMillis()
        sendPinchZoom()
        clearLiveGestureFeedback()
    }

    private fun sendPinchZoom() {
        val scale = pinchZoom
        scope.launch {
            runCatching {
                engine.call("playerZoom", JSONObject().put("scale", scale.toDouble()))
            }
        }
    }

    // ---- Layout (set by the composable) ----
    var layoutSize by mutableStateOf(IntSize.Zero)
    var metrics: PlayerLayoutMetrics = PlayerLayoutMetrics.fromWidth(0.dp)
    var horizontalSafePadding: Dp = 0.dp
    var sliderEdgePadding: Dp = 0.dp
    var overlayBottomPadding: Dp = 0.dp
    var sideGestureSystemEdgeExclusionPx: Float = 0f
    var horizontalSeekSystemEdgeExclusionPx: Float = 0f

    // ---- Tracks / subtitles ----
    var audioTracks by mutableStateOf<List<AudioTrack>>(emptyList())
    var subtitleTracks by mutableStateOf<List<SubtitleTrack>>(emptyList())
    var videoTracks by mutableStateOf<List<VideoTrack>>(emptyList())
    var selectedAudioIndex by mutableStateOf(-1)
    var selectedSubtitleIndex by mutableStateOf(-1)
    /** -1 = Auto (adaptive); otherwise the pinned VideoTrack index. */
    var selectedVideoIndex by mutableStateOf(-1)
    var addonSubtitles by mutableStateOf<List<AddonSubtitle>>(emptyList())
    var selectedAddonSubtitleId by mutableStateOf<String?>(null)
    var useCustomSubtitles by mutableStateOf(false)
    var isLoadingAddonSubtitles by mutableStateOf(false)
    var subtitleStyle by mutableStateOf(SubtitleStyleState.DEFAULT)
    var subtitleDelayMs by mutableStateOf(0)
    // (v2.6.5 playback) The user's subtitle language as a code
    // (Settings subLang, loaded in loadPlayerSettings; default
    // matches the EngineStore default বাংলা). Addic7ed search
    // tries this first, then English.
    private var subtitleLanguageCode: String = "bn"
    var subtitleCueText by mutableStateOf("")
    private var subtitleCueJob: Job? = null

    // ---- Panels / modals ----
    var showAudioModal by mutableStateOf(false)
    var showSubtitleModal by mutableStateOf(false)
    var showQualityModal by mutableStateOf(false)
    var showSourcesPanel by mutableStateOf(false)
    var showEpisodesPanel by mutableStateOf(false)
    var showChaptersPanel by mutableStateOf(false)
    var showStreamInfo by mutableStateOf(false)
    var showSpeedPanel by mutableStateOf(false)
    val isPanelOpen: Boolean
        get() = showAudioModal || showSubtitleModal || showQualityModal ||
            showSourcesPanel || showEpisodesPanel || showChaptersPanel ||
            showStreamInfo || showSpeedPanel

    // ---- Chapters / skip / episodes / sources ----
    // (v2.1.29) Episodes/next are fed by MainActivity; chapters
    // still have no data source and stay empty. (v2.5.4, step 2)
    // Skip intervals are fed by CloudStream's video-skip engine
    // (AniSkip/TheIntroDB/IntroDb via the engine bridge) — real
    // markers only; no stamps = the button never appears.
    var chapters by mutableStateOf<List<PlayerChapter>>(emptyList())
    var skipIntervals by mutableStateOf<List<SkipInterval>>(emptyList())
    var skipIntervalDismissed by mutableStateOf(false)
    /** (v2.5.4) CloudStream skip-op setting, read per play. */
    var skipIntroEnabled by mutableStateOf(true)
    /** (v2.5.4) Provider url of this play, for the stamp lookup. */
    var playUrl: String = ""
    private var skipFetchKey: String? = null
    var nextEpisodeInfo by mutableStateOf<NextEpisodeInfo?>(null)
    var showNextEpisodeCard by mutableStateOf(false)
    // (v2.1.29) Next-episode card dismissal for THIS play only:
    // reset on every play mount / episode feed, so dismissing the
    // card once never silences it for the next episode.
    var nextEpisodeDismissed by mutableStateOf(false)
    /** (v2.5.1) CloudStream autoplay-next setting, read per play. */
    var autoPlayNextEnabled by mutableStateOf(false)
    private var autoNextFired = false
    var episodes by mutableStateOf<List<PlayerEpisode>>(emptyList())
    /** Previous row within the same dub/order as Next (see
     *  setEpisodes); null at the first episode. Fed only by
     *  setEpisodes, so a movie/download clears it with the list. */
    var previousEpisode by mutableStateOf<PlayerEpisode?>(null)
    // (v2.1.29) Id (list index string) of the episode now playing,
    // for the Episodes-panel highlight — matched by id, never by
    // episode number (S1E1 and S2E1 share a number).
    var currentEpisodeId by mutableStateOf<String?>(null)
    var sourceLinks by mutableStateOf<List<ZaynPlayerLink>>(emptyList())
    // (2026-12-16 Quality+Server panel) Server chosen in the panel +
    // true while its stream loads, so the resolution column shows a
    // loading state instead of the previous server's renditions.
    var selectedServerUrl by mutableStateOf<String?>(null)
    var serverSwitching by mutableStateOf(false)
    var sourcesLoading by mutableStateOf(false)
    var sourcesError by mutableStateOf<String?>(null)
    // (Phase 6) Server feed: MainActivity fills this when a play starts
    // (auto mode) or on demand (manual mode / Sources tap). The Sources
    // action shows whenever sources are available for this play, even
    // before the list arrives (loading state); the panel itself shows
    // the honest empty state when the list is empty.
    var sourcesAvailable by mutableStateOf(false)
    var onServerSelected: ((ZaynPlayerLink) -> Unit)? = null
    var onSourcesRequested: (() -> Unit)? = null
    // (v2.1.29) Episode tap / Next-episode: MainActivity owns the
    // episode rows' opaque data + the play starter, so the switch
    // routes back there (same pattern as onServerSelected).
    var onEpisodeSelected: ((PlayerEpisode) -> Unit)? = null
    // (v2.1.29) Open-in-external: MainActivity owns lastPlayParams;
    // the old empty-params externalPlay call here always failed
    // silently (provider_not_found, swallowed).
    var onOpenExternalPlayer: (() -> Unit)? = null
    // (v2.1.29 seek-error) Error-overlay Retry: MainActivity re-plays
    // the current title at the current position with fresh links
    // (fastest server); null (a download) falls back to the engine's
    // same-source "retry" control.
    var onRetryPlayback: (() -> Unit)? = null
    private var subtitleDelayPersistJob: Job? = null

    // ---- PiP ----
    var isInPip by mutableStateOf(false)

    // ---- Derived ----
    val displayedPositionMs: Long get() = scrubbingPositionMs ?: snapshot.positionMs
    val currentGestureFeedback: GestureFeedbackState? get() = liveGestureFeedback ?: gestureFeedback
    /** (v2.1.44) Lower-left badges under the title: the ACTUAL
     *  playing quality + the ACTUAL selected audio language, both
     *  live. Quality follows the real video height in every state
     *  snapshot (see applyStateSnapshot), so an adaptive switch
     *  (480p -> 720p) updates the chip by itself; audio follows
     *  the selected track / engine-reported language and updates
     *  the moment the user picks another audio track. Real
     *  values only: an unknown language shows no chip, never a
     *  guessed one. */
    val badges: List<PlayerBadge>
        get() {
            val out = mutableListOf<PlayerBadge>()
            if (qualityLabel.isNotBlank()) out += PlayerBadge(qualityLabel)
            val track = audioTracks.firstOrNull { it.index == selectedAudioIndex }
                ?: audioTracks.firstOrNull { it.isSelected }
            val langRaw = track?.language?.takeIf { it.isNotBlank() } ?: audioLang
            val langName = langRaw?.let { languageLabelForCode(it) }
                ?.takeIf { it != PlayerStrings.UNKNOWN }
                ?: langRaw?.trim()?.takeIf {
                    it.isNotBlank() && !it.equals("null", true) &&
                        !it.equals("und", true)
                }
            if (!langName.isNullOrBlank() &&
                out.none { it.label.equals(langName, true) }
            ) {
                out += PlayerBadge(langName)
            }
            return out
        }
    val activeSkipInterval: SkipInterval?
        get() {
            if (skipIntervals.isEmpty() || skipIntervalDismissed) return null
            val posSec = snapshot.positionMs / 1000.0
            return skipIntervals.firstOrNull { it.startTime <= posSec && posSec < it.endTime }
        }
    val mediaInfo: PlayerMediaInfo
        get() = PlayerMediaInfo(
            videoWidth = snapshot.videoWidth.takeIf { it > 0 },
            videoHeight = snapshot.videoHeight.takeIf { it > 0 },
        )

    // ---- Engine calls (all through ZaynEngine.call) ----

    private fun engineCall(action: String, value: Double? = null) {
        scope.launch {
            runCatching {
                val params = JSONObject().put("action", action)
                if (value != null) params.put("value", value)
                val reply = engine.call("playerControl", params)
                applyControlReply(reply)
            }
        }
    }

    private fun engineCallParams(action: String, extra: JSONObject.() -> Unit) {
        scope.launch {
            runCatching {
                val params = JSONObject().put("action", action).apply(extra)
                val reply = engine.call("playerControl", params)
                applyControlReply(reply)
            }
        }
    }

    /** A control reply is ok({state}) = {ok:true, data:{state}} or
     *  err(code, message) = {ok:false, code, message} (ZaynEngine.kt
     *  ok:6308 / err:6311 / playerControl:5278). Apply the snapshot the
     *  same way a playerState event is applied. */
    private fun applyControlReply(reply: JSONObject) {
        if (!reply.optBoolean("ok", false)) {
            if (reply.str("code") == "playback_error") {
                showControlPlaybackError(reply.str("detail", ""))
            }
            return
        }
        reply.optJSONObject("data")?.optJSONObject("state")?.let { applyStateSnapshot(it) }
    }

    /** Parse ZaynPlayer.stateSnapshot() (ZaynPlayer.kt:1625):
     *  playing/buffering/posSec/durSec/bufferedSec/rate/volume/videoW/
     *  videoH/muted/qualityLabel/source/audio. */
    fun applyStateSnapshot(json: JSONObject) {
        val playing = json.optBoolean("playing", false)
        val playWhenReady = json.optBoolean("playWhenReady", playing)
        val buffering = json.optBoolean("buffering", false)
        val posMs = json.optInt("posSec", 0) * 1000L
        val durMs = json.optInt("durSec", 0) * 1000L
        val bufferedMs = json.optInt("bufferedSec", 0) * 1000L
        val rate = json.optDouble("rate", 1.0).toFloat()
        val videoW = json.optInt("videoW", 0)
        val videoH = json.optInt("videoH", 0)
        val displayVideoW = json.optInt("displayVideoW", 0)
        val displayVideoH = json.optInt("displayVideoH", 0)
        val playGeneration = json.optInt("playGeneration", -1)
        if (json.has("error") && !json.isNull("error")) {
            showControlPlaybackError(json.str("errorClass", ""))
        }
        maybeFetchSkipStamps(durMs)
        snapshot = PlayerPlaybackSnapshot(
            isLoading = buffering || (playWhenReady && !playing),
            isOpening = !initialLoadCompleted,
            isPlaying = playing,
            playWhenReady = playWhenReady,
            isEnded = isEnded,
            durationMs = durMs,
            positionMs = posMs,
            bufferedPositionMs = bufferedMs,
            playbackSpeed = rate,
            videoWidth = videoW,
            videoHeight = videoH,
            displayVideoWidth = displayVideoW,
            displayVideoHeight = displayVideoH,
            playGeneration = playGeneration,
        )
        lastSnapshotAtMs = System.currentTimeMillis()
        maybeForcePortraitFit(displayVideoW, displayVideoH, playGeneration)
        // (v2.1.44 quality auto-update) The engine's qualityLabel
        // is the LINK's claimed quality / last manually pinned
        // rendition: on an adaptive stream the picture can switch
        // 480p -> 720p by itself while that label stays stale
        // (owner report 2026-12-16 — the chip only changed when he
        // changed quality manually). The snapshot's videoH is the
        // real current video height (updated by the engine on
        // every video-size change and pushed at once), so the
        // chip derives from it whenever it is known and updates
        // automatically; the engine label is only the pre-first-
        // frame fallback.
        qualityLabel = if (videoH > 0) "${videoH}p" else json.str("qualityLabel", "")
        sourceLabel = json.str("source", "")
        audioLang = json.str("audio", "").takeIf { it.isNotBlank() }
        if (playing) {
            isEnded = false
            // (v2.1.54) Playing proves the session is alive: a stale
            // final-failure event from a previous session/recovery
            // must not leave a full-screen error over playing video.
            errorMessage = null
            deadSessionLatched = false
            // (v2.2.1) Playing alone never lifts the opening
            // screen: the first frame must also have rendered, so
            // the player interface opens on directly-playing
            // video, never on a second loading spinner.
            // (v2.6.1) Advancing position no longer counts as a
            // frame: audio-only playback advances the position
            // with no video at all, and lifting the gate on it
            // showed a black player instead of the opening
            // screen + bounded recovery. Only the real
            // playerFirstFrame event sets firstFrameReceived.
            if (!initialLoadCompleted) {
                if (lastPlayingPosMs >= 0L && posMs > lastPlayingPosMs) {
                    advancingSnapshots++
                } else if (posMs < lastPlayingPosMs) {
                    advancingSnapshots = 0
                }
                lastPlayingPosMs = posMs
            }
            completeInitialLoadIfReady()
        } else {
            advancingSnapshots = 0
            lastPlayingPosMs = -1L
            // (v2.2.7) Once the gate lifted (first frame or
            // advancing position) it never drops back over a
            // stall/pause during the ring sweep — the old
            // drop-back could re-hide a stream that had
            // already started playing.
        }
        // (v2.1.41 Glass Ring) Real milestones only (see
        // openingProgress). Buffered-ahead counts only after the
        // tracks milestone, so a previous play's stale buffered
        // value can never inflate a new play's percentage.
        if (!initialLoadCompleted) {
            // (v2.1.74) Even 1-100 mapping of REAL progress:
            // open 1% -> buffering 18% -> tracks 45% -> buffered
            // ahead continuous 45-87% (0-8 s ahead) -> playing
            // 94% -> first frame + playing 100%. The old
            // 5/30/60/75/85 steps sat stuck then jumped;
            // buffered-ahead now moves the ring continuously
            // between milestones. Monotonic: never backwards,
            // never past a real signal. (v2.2.1) 100% is reserved
            // for the ready handoff (first frame AND playing);
            // either signal alone caps at 99%.
            var target = openingProgress
            if (buffering) target = maxOf(target, 0.18f)
            if (target >= 0.45f) {
                val aheadMs = (bufferedMs - posMs).coerceAtLeast(0L)
                val aheadFrac = (aheadMs / 8_000f).coerceIn(0f, 1f)
                target = maxOf(target, 0.45f + 0.42f * aheadFrac)
            }
            if (playing) target = maxOf(target, 0.94f)
            if (playing || firstFrameReceived) target = maxOf(target, 0.99f)
            openingProgress = target.coerceAtMost(0.99f)
        }
        // (v2.1.29) Next-episode card: manual tap only (no autoplay
        // countdown), shown in the last 30 s when a next episode
        // exists and the user has not dismissed it for this play.
        showNextEpisodeCard = durMs > 0L && durMs - posMs <= 30_000L &&
            nextEpisodeInfo != null && !nextEpisodeDismissed
    }

    /** Portrait-Fit one-shot (see the resize fields): consume
     *  on the first valid rotation-corrected display size that
     *  belongs to a NEW engine play (generation past the
     *  arm-time baseline). Snapshots from the previous video
     *  during an episode switch's resolve carry the baseline
     *  generation and never consume it; an invalid (0) size
     *  never consumes it either. Portrait forces Fit + zoom 1
     *  (the resize label follows resizeMode) WITHOUT writing
     *  the saved aspectRatio setting; landscape/square leave
     *  the saved mode exactly as restored. No gesture pill:
     *  the opening screen owns this moment. */
    private fun maybeForcePortraitFit(
        displayVideoW: Int,
        displayVideoH: Int,
        playGeneration: Int,
    ) {
        if (portraitFitArmGeneration < 0) return
        if (displayVideoW <= 0 || displayVideoH <= 0) return
        if (playGeneration <= portraitFitArmBaselinePlayGeneration) return
        val generation = portraitFitArmGeneration
        portraitFitArmGeneration = -1
        if (displayVideoH <= displayVideoW) return
        portraitFitForcedGeneration = generation
        resizeMode = PlayerResizeMode.Fit
        pinchZoom = 1f
        scope.launch {
            runCatching {
                engine.call(
                    "playerAspect",
                    JSONObject().put("ratio", "fit").put("explicit", false),
                )
            }
        }
    }

    /** (v2.2.1 opening handoff) The ONE place the initial load
     *  completes: first frame rendered AND actually playing.
     *  Until both are true the opening (server-loading) screen
     *  stays up and the player interface is not composed at all
     *  (ZaynPlayerScreen gates controls/watermark/subtitles on
     *  it), so there is no second loading spinner on the player:
     *  when the interface appears, the video is already playing
     *  and snapshot.isLoading is false. */
    private fun completeInitialLoadIfReady() {
        // (v2.6.1) Lift only on a real rendered first frame
        // (playerFirstFrame). Advancing audio position is not a
        // frame and must never open the player interface.
        if (initialLoadCompleted || !firstFrameReceived) return
        initialLoadCompleted = true
        openingProgress = 1f
        errorMessage = null
        deadSessionLatched = false
        pausedOverlayVisible = false
        serverSwitching = false
        // The snapshot that proved readiness still carries the
        // pre-handoff isOpening flag; refresh it so nothing
        // downstream can paint an opening/loading state.
        snapshot = snapshot.copy(isLoading = false, isOpening = false)
    }

    /** (v2.2.1) The ring has visibly counted to 100% and the
     *  opening screen lifts: open the player interface now, on
     *  already-playing video, with controls shown (the auto-hide
     *  timer re-arms from this tick). */
    fun completeOpeningAnimation() {
        if (openingAnimationCompleted) return
        openingAnimationCompleted = true
        controlsVisible = true
        controlsActivityTick++
    }

    /** (v2.2.1) Re-arm the opening gate for a genuinely new
     *  attempt (new play / retry / recovery before first play):
     *  both ready signals must be earned again. */
    private fun resetOpeningGate() {
        initialLoadCompleted = false
        firstFrameReceived = false
        advancingSnapshots = 0
        lastPlayingPosMs = -1L
        openingProgress = 0.01f
        openingAnimationCompleted = false
        openingSession++
    }

    /** (v2.1.29 seek-error) Show the error overlay with the REAL
     *  reason for the engine's error class — the subtitle used to
     *  repeat the "Playback error" title. Only reached when the
     *  engine's recovery (same source, then next server) is
     *  exhausted: a recovering error never fires playerError. */
    fun showPlaybackError(errorClass: String?) {
        errorMessage = PlayerStrings.playbackErrorReason(errorClass, isBengaliUi)
        controlsVisible = true
    }

    /** (v2.1.43 audit, tightened v2.1.50 click/seek error) Error
     *  marker arriving on a CONTROL reply or a state snapshot
     *  (seek/resume/toggle/rate refused), as opposed to the real
     *  playerError event. Show the overlay ONLY when the final-
     *  failure event has actually latched this play dead. The old
     *  `|| initialLoadCompleted` clause painted "Playback error"
     *  over playing/recovering video on any such click whenever a
     *  first frame had ever been seen — the manufactured error on
     *  click. A real final failure always fires playerError,
     *  which latches and shows the overlay itself. */
    private fun showControlPlaybackError(errorClass: String?) {
        if (deadSessionLatched) {
            showPlaybackError(errorClass)
        }
    }

    /** (v2.1.29 seek-error) Error-overlay Retry at the same
     *  position. The overlay clears at once; if the retry also
     *  fails, a fresh overlay with its reason replaces it. */
    fun retryPlayback() {
        errorMessage = null
        deadSessionLatched = false
        isEnded = false
        // (v2.1.54) Full per-play reset: this runtime lives in the
        // ViewModel across plays, and leaked lock/panel/pause/track/
        // server state made the next play's drag+options dead
        // (locked shell never composed, stale panel scaffold ate
        // every option tap, stale snapshot fed drag baselines).
        playerControlsLocked = false
        lockedOverlayVisible = false
        pausedOverlayVisible = false
        isHoldToSpeedGestureActive = false
        showAudioModal = false
        showSubtitleModal = false
        showQualityModal = false
        showSourcesPanel = false
        showEpisodesPanel = false
        showChaptersPanel = false
        showStreamInfo = false
        showSpeedPanel = false
        snapshot = PlayerPlaybackSnapshot()
        audioTracks = emptyList()
        subtitleTracks = emptyList()
        videoTracks = emptyList()
        selectedAudioIndex = -1
        selectedSubtitleIndex = -1
        selectedVideoIndex = -1
        selectedServerUrl = null
        serverSwitching = false
        subtitleCueText = ""
        resetOpeningGate()
        controlsVisible = true
        val retry = onRetryPlayback
        if (retry != null) retry() else engineCall("retry")
    }

    fun onEngineEvent(type: String, data: JSONObject) {
        when (type) {
            "playerState" -> applyStateSnapshot(data)
            "playerTracksChanged" -> {
                if (!initialLoadCompleted) {
                    openingProgress = maxOf(openingProgress, 0.45f)
                }
                refreshTracks()
                serverSwitching = false
            }
            // (v2.1.29 seek-error) The final-failure event was
            // previously IGNORED here: the overlay only appeared
            // later, when a seek/resume hit the dead-session latch
            // (owner: "when I seek, this shows"). Show it when it
            // happens, with its reason; a retry starting or a first
            // frame clears it.
            "playerError" -> {
                deadSessionLatched = true
                showPlaybackError(data.str("errorClass", ""))
            }
            "playerRetry" -> {
                errorMessage = null
                deadSessionLatched = false
                // (v2.2.1) Recovery BEFORE the first play is still
                // server loading: it stays on the opening screen
                // and both ready signals must be earned again by
                // the recovering attempt, so a stale first frame
                // from the failed attempt can never open the
                // player onto a buffering spinner. Recovery after
                // playback started keeps the player interface.
                // (v2.2.7) Recovery before first play does NOT
                // reset the ring/session to 1%: the user has
                // already waited through this loading screen,
                // and restarting the count made a recovering
                // play look stuck from zero. Only a new user
                // play (onStageVisible / retryPlayback) resets.
                if (!initialLoadCompleted) {
                    firstFrameReceived = false
                    advancingSnapshots = 0
                    lastPlayingPosMs = -1L
                }
            }
            "playerFirstFrame" -> {
                // (v2.2.1) First frame alone does not open the
                // player: cap the ring at 99% until playback is
                // actually playing too (completeInitialLoadIfReady
                // is the only 100% / interface-open path).
                firstFrameReceived = true
                errorMessage = null
                deadSessionLatched = false
                if (initialLoadCompleted) serverSwitching = false
                completeInitialLoadIfReady()
            }
            "playerEnded" -> {
                isEnded = true
                controlsVisible = !playerControlsLocked
                // (v2.5.1 owner) CloudStream autoplay-next: only
                // when the setting is on, a next episode exists and
                // the user did not dismiss it for this play. Fires
                // once per play (autoNextFired); the manual card
                // path is unchanged when the setting is off.
                if (autoPlayNextEnabled && !autoNextFired &&
                    nextEpisodeInfo != null && !nextEpisodeDismissed
                ) {
                    autoNextFired = true
                    playNextEpisode()
                }
            }
            "subtitleCues" -> onSubtitleCue(data.str("text", ""))
        }
    }

    /** Subtitle cue text from the engine (ZaynPlayer emits subtitleCues
     *  with {text}; the page renders it in #sub-overlay — hidden while the
     *  native player is up, so Compose renders it). The style-panel delay
     *  shifts display by subtitleDelayMs (persisted as subDelayMs;
     *  Zayn has no subtitle-delay engine API, so the shift is here). */
    private fun onSubtitleCue(text: String) {
        subtitleCueJob?.cancel()
        if (subtitleDelayMs == 0) {
            subtitleCueText = text
            return
        }
        subtitleCueJob = scope.launch {
            if (subtitleDelayMs > 0) delay(subtitleDelayMs.toLong())
            subtitleCueText = text
        }
    }

    // ---- Playback actions (Nuvio PlayerScreenRuntimeGestureActions.kt) ----

    fun togglePlayback() {
        // Buffering/recovering (playWhenReady, not yet playing) must
        // pause on tap, not send a no-op resume.
        if (snapshot.isPlaying || snapshot.playWhenReady) {
            engineCall("pause")
        } else {
            if (isEnded) engineCall("seek", 0.0)
            engineCall("resume")
            isEnded = false
        }
        controlsVisible = true
    }

    fun pausePlayback() {
        engineCall("pause")
    }

    fun seekBy(offsetMs: Long) {
        val fromMs = snapshot.positionMs.coerceAtLeast(0L)
        val requestedMs = (fromMs + offsetMs).coerceAtLeast(0L)
            .let { if (snapshot.durationMs > 0L) it.coerceAtMost(snapshot.durationMs) else it }
        engineCall("seek", requestedMs / 1000.0)
        controlsVisible = true
        when {
            offsetMs > 0L -> showSeekFeedback(PlayerSeekDirection.Forward, offsetMs)
            offsetMs < 0L -> showSeekFeedback(PlayerSeekDirection.Backward, abs(offsetMs))
        }
    }

    fun seekTo(positionMs: Long) {
        engineCall("seek", positionMs / 1000.0)
    }

    fun finishTimelineScrub(targetMs: Long) {
        isScrubbingTimeline = false
        scrubbingPositionMs = null
        seekTo(targetMs)
    }

    fun selectChapter(index: Int) {
        val chapter = chapters.getOrNull(index) ?: return
        seekTo(chapter.startMs)
        showChaptersPanel = false
        controlsVisible = true
    }

    fun cycleResizeMode() {
        // Explicit choice for this video: cancel any pending
        // portrait-Fit one-shot and stop a late saved-aspect
        // restore for this mount from overwriting the tap.
        portraitFitArmGeneration = -1
        explicitAspectGeneration = playMountGeneration
        val nextMode = resizeMode.next()
        resizeMode = nextMode
        // (v2.1.53 pinch zoom) The resize button resets the pinch
        // factor (the engine does the same in setAspectRatio).
        pinchZoom = 1f
        // Preview order Fit -> Fill -> Zoom -> Stretch; the engine
        // applies each mode for real (stretch = preview scale).
        scope.launch {
            runCatching {
                engine.call(
                    "playerAspect",
                    JSONObject().put("ratio", nextMode.name.lowercase())
                        .put("explicit", true),
                )
            }
            // (v2.1.27 Fix 6) Persist the mode: the `aspectRatio`
            // setting ("Saved aspect ratio: the ratio Samim sets once
            // stays set across restarts") was stored but never written
            // or read. Restored by loadPlayerSettings() on the next play.
            runCatching {
                engine.call(
                    "settingsSet",
                    JSONObject().put("key", "aspectRatio").put("value", nextMode.name.lowercase()),
                )
            }
        }
        showGestureMessage(nextMode.label)
        controlsVisible = true
    }

    fun selectPlaybackSpeed(speed: Float) {
        engineCall("rate", speed.toDouble())
        showGestureMessage(formatPlaybackSpeedLabel(speed))
        controlsVisible = true
        scope.launch {
            delay(260)
            showSpeedPanel = false
        }
    }

    fun cyclePlaybackSpeed() {
        // Nuvio verbatim (GestureActions.kt:277): [1, 1.25, 1.5, 2].
        val speeds = listOf(1f, 1.25f, 1.5f, 2f)
        val current = snapshot.playbackSpeed
        val next = speeds.firstOrNull { it > current + 0.01f } ?: speeds.first()
        engineCall("rate", next.toDouble())
        showGestureMessage(formatPlaybackSpeedLabel(next))
        controlsVisible = true
    }

    fun openInExternalPlayer() {
        // (v2.1.29) Route through MainActivity, which holds the real
        // lastPlayParams (providerName, url/episodeData, title) and
        // toasts on failure. The old empty-params call here resolved
        // nothing and swallowed the error — the button never worked.
        onOpenExternalPlayer?.invoke()
    }

    // ---- Lock (Nuvio GestureActions.kt lockPlayerControls/unlockPlayerControls) ----

    fun lockPlayerControls() {
        playerControlsLocked = true
        controlsVisible = false
        lockedOverlayVisible = false
        pausedOverlayVisible = false
        isScrubbingTimeline = false
        scrubbingPositionMs = null
        gestureMessageJob?.cancel()
        gestureFeedback = null
        liveGestureFeedback = null
        renderedGestureFeedback = null
        showAudioModal = false
        showSubtitleModal = false
        showQualityModal = false
        showSourcesPanel = false
        showEpisodesPanel = false
        showChaptersPanel = false
        showStreamInfo = false
        showSpeedPanel = false
    }

    fun unlockPlayerControls() {
        playerControlsLocked = false
        lockedOverlayVisible = false
        controlsVisible = true
    }

    fun revealLockedOverlay() {
        controlsVisible = false
        lockedOverlayVisible = true
    }

    // ---- Gesture feedback (Nuvio GestureActions.kt) ----

    fun showGestureFeedback(feedback: GestureFeedbackState) {
        gestureMessageJob?.cancel()
        gestureFeedback = feedback
        gestureMessageJob = scope.launch {
            delay(PlayerGestureFeedbackMs)
            gestureFeedback = null
        }
    }

    fun showGestureMessage(message: String) {
        showGestureFeedback(GestureFeedbackState(message = message))
    }

    fun clearLiveGestureFeedback() {
        liveGestureFeedback = null
    }

    fun showSeekFeedback(direction: PlayerSeekDirection, amountMs: Long) {
        val seconds = amountMs / 1000L
        if (seconds <= 0L) return
        showGestureFeedback(
            GestureFeedbackState(
                message = if (direction == PlayerSeekDirection.Forward) {
                    PlayerStrings.seekFeedbackForward(seconds)
                } else {
                    PlayerStrings.seekFeedbackBackward(seconds)
                },
                icon = if (direction == PlayerSeekDirection.Forward) {
                    GestureFeedbackIcon.SeekForward
                } else {
                    GestureFeedbackIcon.SeekBackward
                },
            ),
        )
    }

    fun showHorizontalSeekPreview(previewPositionMs: Long, baselinePositionMs: Long) {
        // (v2.1.27 Fix 6) "Swipe to seek" off: a horizontal drag
        // previews nothing (commitHorizontalSeek is gated the same way).
        if (!swipeSeekEnabled) return
        val deltaMs = previewPositionMs - baselinePositionMs
        val direction = if (deltaMs < 0L) PlayerSeekDirection.Backward else PlayerSeekDirection.Forward
        liveGestureFeedback = GestureFeedbackState(
            message = formatPlaybackTime(previewPositionMs),
            icon = if (direction == PlayerSeekDirection.Forward) {
                GestureFeedbackIcon.SeekForward
            } else {
                GestureFeedbackIcon.SeekBackward
            },
            secondaryMessage = if (deltaMs >= 0L) {
                PlayerStrings.seekFeedbackForward((abs(deltaMs) / 1000f).roundToInt().toLong())
            } else {
                PlayerStrings.seekFeedbackBackward((abs(deltaMs) / 1000f).roundToInt().toLong())
            },
            secondaryMessageColor = if (direction == PlayerSeekDirection.Forward) {
                androidx.compose.ui.graphics.Color(0xFFFFFFFF)
            } else {
                androidx.compose.ui.graphics.Color(0xFFA3A3A3)
            },
        )
    }

    fun showBrightnessFeedback(level: Float) {
        // (v2.6.5 playback) Extra brightness reads to 200%; the
        // level bar itself stays full above 100% (same UI).
        val percentage = (level.coerceIn(0f, 2f) * 100f).roundToInt()
        showGestureFeedback(
            GestureFeedbackState(
                message = PlayerStrings.brightnessLevel("$percentage%"),
                icon = GestureFeedbackIcon.Brightness,
                level = level.coerceIn(0f, 1f),
            ),
        )
    }

    fun showVolumeFeedback(level: PlayerAudioLevel) {
        // (v2.6.5 playback) Volume boost reads to 200%; the level
        // bar itself stays full above 100% (same UI).
        val percentage = (level.fraction.coerceIn(0f, 2f) * 100f).roundToInt()
        showGestureFeedback(
            GestureFeedbackState(
                message = if (level.isMuted) PlayerStrings.MUTED
                else PlayerStrings.volumeLevel("$percentage%"),
                icon = if (level.isMuted) GestureFeedbackIcon.VolumeMuted else GestureFeedbackIcon.Volume,
                isDanger = level.isMuted,
                level = if (level.isMuted) 0f else level.fraction.coerceIn(0f, 1f),
            ),
        )
    }

    fun changeVolumeBy(delta: Float) {
        val controller = gestureController ?: return
        val current = controller.currentVolume()?.fraction ?: return
        controller.setVolume(current + delta)?.let(::showVolumeFeedback)
    }

    // ---- Double-tap / hold-to-speed (Nuvio GestureActions.kt) ----

    fun handleDoubleTapSeek(direction: PlayerSeekDirection) {
        val currentPositionMs = snapshot.positionMs.coerceAtLeast(0L)
        val currentSeekState = accumulatedSeekState
        val nextState = if (currentSeekState?.direction == direction) {
            currentSeekState.copy(amountMs = currentSeekState.amountMs + doubleTapSeekStepMs)
        } else {
            PlayerAccumulatedSeekState(
                direction = direction,
                baselinePositionMs = currentPositionMs,
                amountMs = doubleTapSeekStepMs,
            )
        }
        val maxDurationMs = snapshot.durationMs.takeIf { it > 0L }
        val requestedPositionMs = when (direction) {
            PlayerSeekDirection.Backward -> {
                (nextState.baselinePositionMs - nextState.amountMs).coerceAtLeast(0L)
            }
            PlayerSeekDirection.Forward -> {
                val unclamped = nextState.baselinePositionMs + nextState.amountMs
                maxDurationMs?.let { unclamped.coerceAtMost(it) } ?: unclamped
            }
        }
        accumulatedSeekState = nextState
        seekTo(requestedPositionMs)
        showSeekFeedback(direction, nextState.amountMs)

        accumulatedSeekResetJob?.cancel()
        accumulatedSeekResetJob = scope.launch {
            delay(PlayerDoubleTapSeekResetDelayMs)
            accumulatedSeekState = null
        }
    }

    fun activateHoldToSpeed() {
        // (v2.1.27 Fix 6) "Hold for 2x speed" off: long-press does nothing.
        if (!holdToSpeedEnabled) return
        val controllerSpeed = snapshot.playbackSpeed
        val targetSpeed = 2f
        if (abs(controllerSpeed - targetSpeed) < 0.01f) return
        if (speedBoostRestoreSpeed != null) return
        isHoldToSpeedGestureActive = true
        speedBoostRestoreSpeed = controllerSpeed
        engineCall("rate", targetSpeed.toDouble())
        liveGestureFeedback = GestureFeedbackState(
            message = formatPlaybackSpeedLabel(targetSpeed),
            icon = GestureFeedbackIcon.Speed,
        )
    }

    fun deactivateHoldToSpeed() {
        isHoldToSpeedGestureActive = false
        val restoreSpeed = speedBoostRestoreSpeed ?: return
        engineCall("rate", restoreSpeed.toDouble())
        speedBoostRestoreSpeed = null
        liveGestureFeedback = null
    }

    // ---- Surface gesture callbacks (Nuvio GestureActions.kt rememberSurfaceGestureCallbacks) ----

    @Composable
    fun rememberSurfaceGestureCallbacks(): PlayerSurfaceGestureCallbacks {
        val onSurfaceTap = rememberUpdatedState { offset: Offset ->
            if (playerControlsLocked) {
                revealLockedOverlay()
                return@rememberUpdatedState
            }
            val centerStart = layoutSize.width * PlayerLeftGestureBoundary
            val centerEnd = layoutSize.width * PlayerRightGestureBoundary
            if (controlsVisible && offset.x in centerStart..centerEnd) {
                controlsVisible = false
            } else {
                controlsVisible = !controlsVisible
            }
            // (2026-12-16 auto-hide fix) Every tap is activity:
            // re-arm the auto-hide timer.
            controlsActivityTick++
        }
        val onSurfaceDoubleTap = rememberUpdatedState { offset: Offset ->
            if (playerControlsLocked) {
                revealLockedOverlay()
                return@rememberUpdatedState
            }
            when {
                offset.x < layoutSize.width * PlayerLeftGestureBoundary -> {
                    // (v2.1.27 Fix 6) "Double-tap to seek" off: a side
                    // double-tap does nothing.
                    if (doubleTapSeekEnabled) handleDoubleTapSeek(PlayerSeekDirection.Backward)
                }
                offset.x > layoutSize.width * PlayerRightGestureBoundary -> {
                    if (doubleTapSeekEnabled) handleDoubleTapSeek(PlayerSeekDirection.Forward)
                }
                // (v2.1.27 Fix 6) "Double-tap to pause": a centre
                // double-tap pauses/resumes instead of toggling the
                // controls. Off (default): centre double-tap toggles
                // the controls, as before.
                else -> if (doubleTapPauseEnabled) togglePlayback() else controlsVisible = !controlsVisible
            }
        }
        return PlayerSurfaceGestureCallbacks(
            onSurfaceTap = onSurfaceTap,
            onSurfaceDoubleTap = onSurfaceDoubleTap,
            activateHoldToSpeed = rememberUpdatedState(::activateHoldToSpeed),
            deactivateHoldToSpeed = rememberUpdatedState(::deactivateHoldToSpeed),
            showHorizontalSeekPreview = rememberUpdatedState(::showHorizontalSeekPreview),
            showBrightnessFeedback = rememberUpdatedState(::showBrightnessFeedback),
            showVolumeFeedback = rememberUpdatedState(::showVolumeFeedback),
            clearLiveGestureFeedback = rememberUpdatedState(::clearLiveGestureFeedback),
            revealLockedOverlay = rememberUpdatedState(::revealLockedOverlay),
            isHoldToSpeedGestureActive = rememberUpdatedState(isHoldToSpeedGestureActive),
            // (v2.1.27 Fix 6) Drag gestures as a whole are on while
            // either swipe is on; the per-swipe gates live in the
            // drag controller (brightness/volume, null when off) and
            // in showHorizontalSeekPreview / commitHorizontalSeek
            // (seek, no-op when off).
            touchGesturesEnabled = rememberUpdatedState(swipeSeekEnabled || swipeBVEnabled),
            playerControlsLocked = rememberUpdatedState(playerControlsLocked),
            currentPositionMs = rememberUpdatedState(snapshot.positionMs.coerceAtLeast(0L)),
            currentDurationMs = rememberUpdatedState(snapshot.durationMs),
            commitHorizontalSeek = rememberUpdatedState { requestedPositionMs: Long ->
                // (v2.1.27 Fix 6) "Swipe to seek" off: a horizontal
                // drag commits nothing.
                if (!swipeSeekEnabled) return@rememberUpdatedState
                seekTo(requestedPositionMs)
                clearLiveGestureFeedback()
            },
            onPinchZoom = rememberUpdatedState(::onPinchZoom),
            commitPinchZoom = rememberUpdatedState(::commitPinchZoom),
            centreEpisodeSwipeEnabled = rememberUpdatedState(centreEpisodeSwipeEnabled),
            showCentreEpisodeSwipePreview = rememberUpdatedState(::showCentreEpisodeSwipePreview),
            commitCentreEpisodeSwipe = rememberUpdatedState(::commitCentreEpisodeSwipe),
            cancelCentreEpisodeSwipe = rememberUpdatedState(::cancelCentreEpisodeSwipe),
        )
    }

    // ---- Tracks (Nuvio TrackActions.kt refreshTracks, rewired to Zayn) ----

    /** Re-read the engine track inventory (bridge playerTracks) and update
     *  the audio/subtitle lists + selections. Called on
     *  playerTracksChanged and when the audio/subtitle modal opens. */
    fun refreshTracks() {
        scope.launch {
            val reply = runCatching { engine.call("playerTracks", JSONObject()) }.getOrNull() ?: return@launch
            val data = reply.optJSONObject("data") ?: reply
            val audio = data.optJSONArray("audio")
            val subs = data.optJSONArray("subtitles")
            val video = data.optJSONArray("video")
            if (audio == null && subs == null && video == null) return@launch
            // (v2.1.29 null-fix) Real track names only: manifest label
            // and language are JSON null for most HLS renditions, and
            // bare optString turned that into a literal "null" row
            // title (owner report 2026-12-16). Title = the real
            // language name when known, else the manifest label, else
            // an honest numbered fallback — never "null".
            fun realText(raw: String): String? =
                raw.trim().takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            fun langNameOf(lang: String?): String? =
                lang?.let { languageLabelForCode(it) }
                    ?.takeIf { it != PlayerStrings.UNKNOWN }
            val newAudio = mutableListOf<AudioTrack>()
            if (audio != null) {
                for (i in 0 until audio.length()) {
                    val e = audio.optJSONObject(i) ?: continue
                    val lang = realText(e.str("lang", ""))
                    val langName = langNameOf(lang)
                    val manifestLabel = realText(e.str("label", ""))
                    val codec = realText(e.str("codec", ""))
                    newAudio += AudioTrack(
                        index = i,
                        id = e.str("id", ""),
                        label = langName ?: manifestLabel
                            ?: "${PlayerStrings.AUDIO} ${i + 1}",
                        language = lang,
                        isSelected = e.optBoolean("selected", false),
                        detail = listOfNotNull(
                            manifestLabel?.takeIf { it != langName },
                            codec,
                        ).joinToString(" • ").takeIf { it.isNotBlank() },
                    )
                }
            }
            val newSubs = mutableListOf<SubtitleTrack>()
            if (subs != null) {
                for (i in 0 until subs.length()) {
                    val e = subs.optJSONObject(i) ?: continue
                    val lang = realText(e.str("lang", ""))
                    newSubs += SubtitleTrack(
                        index = i,
                        id = e.str("id", ""),
                        label = langNameOf(lang) ?: realText(e.str("label", ""))
                            ?: "${PlayerStrings.SUBTITLES} ${i + 1}",
                        language = lang,
                        isSelected = e.optBoolean("selected", false),
                    )
                }
            }
            // (v2.1.29 quality) Real renditions only, highest first,
            // one row per height (best bitrate wins a tie) — the
            // Quality panel lists exactly what the stream carries.
            val newVideo = mutableListOf<VideoTrack>()
            if (video != null) {
                val rows = mutableListOf<VideoTrack>()
                for (i in 0 until video.length()) {
                    val e = video.optJSONObject(i) ?: continue
                    val height = e.optInt("height", 0)
                    val width = e.optInt("width", 0)
                    val bitrate = e.optInt("bitrate", 0)
                    if (height <= 0) continue
                    val detail = listOfNotNull(
                        if (width > 0) "${width}×$height" else null,
                        if (bitrate > 0) {
                            String.format(java.util.Locale.US, "%.1f Mbps", bitrate / 1_000_000.0)
                        } else {
                            null
                        },
                    ).joinToString(" • ").takeIf { it.isNotBlank() }
                    rows += VideoTrack(
                        index = i,
                        id = e.str("id", ""),
                        label = "${height}p",
                        detail = detail,
                        height = height,
                        isSelected = e.optBoolean("selected", false),
                    )
                }
                rows.groupBy { it.height }
                    .map { (_, same) ->
                        same.firstOrNull { it.isSelected } ?: same.first()
                    }
                    .sortedByDescending { it.height }
                    .forEachIndexed { idx, track ->
                        newVideo += track.copy(index = idx)
                    }
            }
            audioTracks = newAudio
            subtitleTracks = newSubs
            if (video != null) videoTracks = newVideo
            newAudio.firstOrNull { it.isSelected }?.let {
                selectedAudioIndex = it.index
                // (v2.1.44) Keep the lower-left audio-language chip
                // on the real selected track even before the next
                // state snapshot lands.
                (it.language ?: it.label).takeIf { l -> l.isNotBlank() }
                    ?.let { l -> audioLang = l }
            }
            if (!useCustomSubtitles) {
                newSubs.firstOrNull { it.isSelected }?.let { selectedSubtitleIndex = it.index }
            }
        }
    }

    /** (v2.1.29 quality) -1 = Auto; otherwise pin that rendition.
     *  Applied in the engine via TrackSelectionParameters override. */
    fun selectQualityTrack(index: Int) {
        if (index < 0) {
            selectedVideoIndex = -1
            engineCallParams("setQuality") { put("trackId", "") }
        } else {
            val track = videoTracks.firstOrNull { it.index == index } ?: return
            selectedVideoIndex = index
            qualityLabel = track.label
            engineCallParams("setQuality") { put("trackId", track.id) }
        }
        scope.launch {
            delay(260)
            showQualityModal = false
        }
    }

    fun selectAudioTrack(index: Int) {
        val track = audioTracks.firstOrNull { it.index == index } ?: return
        selectedAudioIndex = index
        // (v2.1.44) Lower-left language chip follows the pick at
        // once; the next snapshot/tracks refresh confirms it.
        (track.language ?: track.label).takeIf { it.isNotBlank() }
            ?.let { audioLang = it }
        // playerControl "setAudio" {trackId, lang} (ZaynEngine.kt:5321).
        engineCallParams("setAudio") {
            put("trackId", track.id)
            put("lang", track.language ?: "")
        }
        scope.launch {
            delay(260)
            showAudioModal = false
        }
    }

    fun selectSubtitleTrack(index: Int) {
        if (index < 0) {
            selectedSubtitleIndex = -1
            selectedAddonSubtitleId = null
            useCustomSubtitles = false
            engineCall("setSubtitleOff")
            scope.launch {
                delay(260)
                showSubtitleModal = false
            }
            return
        }
        val track = subtitleTracks.firstOrNull { it.index == index } ?: return
        selectedSubtitleIndex = index
        selectedAddonSubtitleId = null
        useCustomSubtitles = false
        // playerControl "setSubtitleTrack" {trackId, lang} (ZaynEngine.kt:5332).
        engineCallParams("setSubtitleTrack") {
            put("trackId", track.id)
            put("lang", track.language ?: "")
        }
        scope.launch {
            delay(260)
            showSubtitleModal = false
        }
    }

    fun selectAddonSubtitle(addon: AddonSubtitle) {
        selectedAddonSubtitleId = addon.url
        selectedSubtitleIndex = -1
        useCustomSubtitles = true
        // Provider subtitle URL: playerControl "setSubtitleUrl" {url, lang}
        // (ZaynEngine.kt:5338) — attaches the URL to the current item.
        engineCallParams("setSubtitleUrl") {
            put("url", addon.url)
            put("lang", addon.language)
            if (addon.headers.isNotEmpty()) {
                put("headers", JSONObject(addon.headers as Map<*, *>))
            }
        }
        scope.launch {
            delay(260)
            showSubtitleModal = false
        }
    }

    /** (v2.6.5 playback) Settings subLang display name -> code.
     *  "Off" (and anything unknown) searches English: tapping
     *  the addon fetch is an explicit request for subtitles. */
    private fun subtitleCodeForSetting(name: String): String = when (name.trim()) {
        "English" -> "en"
        "বাংলা", "Bengali" -> "bn"
        "हिन्दी", "Hindi" -> "hi"
        "मराठी", "Marathi" -> "mr"
        "తెలుగు", "Telugu" -> "te"
        "தமிழ்", "Tamil" -> "ta"
        "ગુજરાતી", "Gujarati" -> "gu"
        "اردو", "Urdu" -> "ur"
        "ಕನ್ನಡ", "Kannada" -> "kn"
        "ଓଡ଼ିଆ", "Odia" -> "or"
        "മലയാളം", "Malayalam" -> "ml"
        else -> "en"
    }

    /** Fetch downloadable subtitles for the current title (bridge
     *  subtitlesSearch + subtitlesLoad, Addic7ed — no API key).
     *  (v2.6.5 playback) Searches the user's subtitle language
     *  first and falls back to English when it finds nothing
     *  (or Addic7ed has no such language), passing the release
     *  year when the played item carries one so same-title
     *  remakes resolve to the right movie page. */
    fun fetchAddonSubtitles() {
        if (title.isBlank()) return
        isLoadingAddonSubtitles = true
        // Release year from the played item's releaseInfo
        // ("Movie • 2024" / "Series • 2024"); absent = no year.
        val year = releaseInfo?.let {
            Regex("(?:19|20)\\d{2}").find(it)?.value?.toIntOrNull()
        }
        scope.launch {
            // Fresh subLang read: the per-play settings load may
            // not have landed yet when the modal opens.
            runCatching { engine.call("settingsGet", JSONObject()) }
                .getOrNull()
                ?.optJSONObject("data")?.optJSONObject("settings")
                ?.let { settings ->
                    subtitleLanguageCode =
                        subtitleCodeForSetting(settings.str("subLang", "বাংলা"))
                }
            // Languages Addic7ed actually carries among the 11
            // app languages (its table has no gu/ur/or): searching
            // those would query its "Completed" bucket, so go
            // straight to the English fallback for them.
            val preferred = subtitleLanguageCode
                .takeIf { it in ADDIC7ED_APP_LANGS } ?: "en"
            var found = searchAddonSubtitles(preferred, year)
            if (found.isEmpty() && preferred != "en") {
                found = searchAddonSubtitles("en", year)
            }
            addonSubtitles = found
            isLoadingAddonSubtitles = false
        }
    }

    private suspend fun searchAddonSubtitles(
        lang: String,
        year: Int?,
    ): List<AddonSubtitle> {
        val params = JSONObject().put("title", title).put("lang", lang)
        if (year != null && year > 0) params.put("year", year)
        val reply = runCatching {
            engine.call("subtitlesSearch", params)
        }.getOrNull()
        val rows = reply?.optJSONObject("data")?.optJSONArray("subtitles")
            ?: reply?.optJSONArray("subtitles")
        val found = mutableListOf<AddonSubtitle>()
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val id = row.str("id", "")
                val url = row.str("url", "")
                if (id.isBlank() && url.isBlank()) continue
                val headerObj = row.optJSONObject("headers")
                val headerMap = LinkedHashMap<String, String>()
                if (headerObj != null) {
                    val keys = headerObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        headerMap[k] = headerObj.optString(k, "")
                    }
                }
                found += AddonSubtitle(
                    id = id,
                    url = url,
                    headers = headerMap,
                    language = row.str("lang", lang),
                    display = row.str("name", "").takeIf { it.isNotBlank() }
                        ?: languageLabelForCode(row.str("lang", lang)),
                    addonName = "Addic7ed",
                )
            }
        }
        return found
    }

    /** Load a searched subtitle's text (subtitlesLoad) and attach it
     *  (playerControl setSubtitle {text, lang} — ZaynPlayer.setSubtitleText). */
    fun loadSearchedSubtitle(addon: AddonSubtitle) {
        scope.launch {
            val reply = runCatching {
                engine.call("subtitlesLoad", JSONObject().put("id", addon.id))
            }.getOrNull() ?: return@launch
            val text = reply.optJSONObject("data")?.str("text", "")
                ?: reply.str("text", "")
            if (text.isBlank()) return@launch
            selectedAddonSubtitleId = addon.url
            selectedSubtitleIndex = -1
            useCustomSubtitles = true
            engineCallParams("setSubtitle") {
                put("text", text)
                put("lang", addon.language)
            }
        }
    }

    fun setSubtitleDelay(delayMs: Int) {
        subtitleDelayMs = delayMs.coerceIn(SUBTITLE_DELAY_MIN_MS, SUBTITLE_DELAY_MAX_MS)
        // (v2.1.29) Persist (subDelayMs, restored by
        // loadPlayerSettings on the next play). Debounced: the
        // slider fires continuously while dragging, and a settings
        // write per step would spam the store.
        subtitleDelayPersistJob?.cancel()
        val value = subtitleDelayMs
        subtitleDelayPersistJob = scope.launch {
            delay(400)
            runCatching {
                engine.call(
                    "settingsSet",
                    JSONObject().put("key", "subDelayMs").put("value", value),
                )
            }
        }
    }

    // (No setSubtitleStyle() function: the `var subtitleStyle` property
    // above already generates that JVM setter — an explicit fun with the
    // same signature is a platform declaration clash. Panel changes go
    // through updateSubtitleStyle() below so they persist.)

    /** (v2.1.29) Style-panel change: apply + persist back to the
     *  Settings subtitle keys (subColor/subSize/subBg/subBold), so
     *  the panel and Settings are one system and the style survives
     *  a restart. Only changed fields are written. The panel's
     *  extra swatches have no Settings value of their own (the
     *  schema holds five colours), so they persist as the nearest
     *  of the five; black has no near value and is not persisted. */
    fun updateSubtitleStyle(newStyle: SubtitleStyleState) {
        val old = subtitleStyle
        subtitleStyle = newStyle
        val writes = mutableListOf<Pair<String, Any>>()
        if (newStyle.textColor != old.textColor) {
            subColorValueFor(newStyle.textColor)?.let { writes.add("subColor" to it) }
        }
        if (newStyle.fontSizeSp != old.fontSizeSp) {
            writes.add(
                "subSize" to when {
                    newStyle.fontSizeSp <= 14 -> "small"
                    newStyle.fontSizeSp <= 18 -> "medium"
                    newStyle.fontSizeSp <= 24 -> "large"
                    else -> "xlarge"
                },
            )
        }
        if (newStyle.backgroundColor != old.backgroundColor) {
            writes.add("subBg" to (newStyle.backgroundColor.alpha > 0f))
        }
        if (newStyle.bold != old.bold) {
            writes.add("subBold" to newStyle.bold)
        }
        if (writes.isEmpty()) return
        scope.launch {
            for ((key, value) in writes) {
                runCatching {
                    engine.call(
                        "settingsSet",
                        JSONObject().put("key", key).put("value", value),
                    )
                }
            }
        }
    }

    /** Settings subColor value -> cue colour. The five colours are
     *  the panel swatches themselves, so a seeded style highlights
     *  its swatch in the panel. */
    private fun colorForSubColor(value: String): Color = when (value) {
        "হলুদ" -> Color(0xFFFFD700)
        "সবুজ" -> Color(0xFF22C55E)
        "আকাশি" -> Color(0xFF00E5FF)
        "গোলাপি" -> Color(0xFFFF5C5C)
        else -> Color.White
    }

    /** Panel swatch -> Settings subColor value (nearest of five). */
    private fun subColorValueFor(color: Color): String? = when (color) {
        Color.White -> "সাদা"
        Color(0xFFFFD700), Color(0xFFF97316) -> "হলুদ"
        Color(0xFF22C55E), Color(0xFF00FF88) -> "সবুজ"
        Color(0xFF00E5FF), Color(0xFF3B82F6) -> "আকাশি"
        Color(0xFFFF5C5C), Color(0xFF9B59B6) -> "গোলাপি"
        else -> null
    }

    // ---- Skip intro / next episode (Nuvio skip package; data-fed only) ----

    /** (v2.5.4, step 2) One stamp lookup per play, once the
     *  real duration is known (AniSkip needs the episode
     *  length). The engine answers from CloudStream's skip
     *  databases; an empty reply leaves the button hidden. */
    private fun maybeFetchSkipStamps(durationMs: Long) {
        if (!skipIntroEnabled || durationMs <= 0L || playUrl.isBlank()) return
        val key = "$playUrl|${seasonNumber ?: -1}|${episodeNumber ?: -1}"
        if (skipFetchKey == key) return
        skipFetchKey = key
        scope.launch {
            val params = JSONObject()
                .put("providerName", providerName)
                .put("url", playUrl)
                .put("durationMs", durationMs)
                .put("hasNextEpisode", nextEpisodeInfo != null)
            seasonNumber?.let { params.put("season", it) }
            episodeNumber?.let { params.put("episode", it) }
            val reply = runCatching { engine.call("skipStamps", params) }.getOrNull()
                ?: return@launch
            if (skipFetchKey != key) return@launch
            val arr = reply.optJSONObject("data")?.optJSONArray("stamps") ?: return@launch
            val out = ArrayList<SkipInterval>()
            for (i in 0 until arr.length()) {
                val row = arr.optJSONObject(i) ?: continue
                val startMs = row.optLong("startMs", -1L)
                val endMs = row.optLong("endMs", -1L)
                if (startMs < 0L || endMs <= startMs) continue
                out += SkipInterval(
                    startTime = startMs / 1000.0,
                    endTime = endMs / 1000.0,
                    type = when (row.str("type", "")) {
                        "Opening" -> "op"
                        "Ending" -> "ed"
                        "MixedOpening" -> "mixed-op"
                        "MixedEnding" -> "mixed-ed"
                        "Credits" -> "credits"
                        "Intro" -> "intro"
                        "Recap" -> "recap"
                        "Preview" -> "preview"
                        else -> "intro"
                    },
                    provider = row.str("source", ""),
                )
            }
            if (out.isNotEmpty()) skipIntervals = out
        }
    }

    fun onSkipInterval(interval: SkipInterval) {
        val action = interval.internalSkipAction(skipIntervals, snapshot.durationMs) ?: return
        val durationMs = snapshot.durationMs
        val requestedMs = if (durationMs > 0L) action.targetMs.coerceAtMost(durationMs - 1) else action.targetMs
        seekTo(requestedMs)
        skipIntervalDismissed = true
    }

    /** (v2.1.29) Episode feed from MainActivity (mapped from the
     *  details EpisodeRows there — :player-ui cannot see
     *  :browse-ui types). An empty list clears the panel, the
     *  highlight and Next — a movie/download play must never show
     *  the previous series' episodes. Next is the following row
     *  within the same dub when the current row carries a dub
     *  status (anime sub/dub lists are grouped in one list);
     *  without a dub it is simply the next row. */
    fun setEpisodes(list: List<PlayerEpisode>, currentIndex: Int) {
        episodes = list
        val current = list.getOrNull(currentIndex)
        currentEpisodeId = current?.id
        nextEpisodeDismissed = false
        autoNextFired = false
        showNextEpisodeCard = false
        val next = if (current == null) {
            null
        } else {
            val dub = current.dub?.takeIf { it.isNotBlank() }
            list.drop(currentIndex + 1).firstOrNull { row ->
                dub == null || row.dub == dub
            }
        }
        // Previous mirrors Next exactly, backwards: same dub
        // when the current row carries one, else the prior row.
        previousEpisode = if (current == null) {
            null
        } else {
            val dub = current.dub?.takeIf { it.isNotBlank() }
            list.take(currentIndex).lastOrNull { row ->
                dub == null || row.dub == dub
            }
        }
        nextEpisodeInfo = next?.let { row ->
            NextEpisodeInfo(
                videoId = row.id,
                season = row.season ?: 0,
                episode = row.episode ?: 0,
                title = row.title,
                thumbnail = row.thumbnail,
                overview = row.overview,
                released = row.released,
                // A listed row is playable; no air-date data exists
                // in the details reply, so none is invented.
                hasAired = true,
                isWatched = false,
                unairedMessage = null,
            )
        }
    }

    /** Episodes-panel tap: close the panel and switch via
     *  MainActivity (progress save + re-play live there). Tapping
     *  the episode already playing only closes the panel. */
    fun selectEpisode(episode: PlayerEpisode) {
        showEpisodesPanel = false
        if (episode.id == currentEpisodeId) return
        controlsVisible = true
        onEpisodeSelected?.invoke(episode)
    }

    /** The ONE episode-switch path (panel tap, Next card,
     *  autoplay, centre swipe): MainActivity saves progress and
     *  re-plays the row through the ordinary starter. */
    private fun switchToEpisode(episode: PlayerEpisode) {
        showNextEpisodeCard = false
        onEpisodeSelected?.invoke(episode)
    }

    fun playNextEpisode() {
        // (v2.1.29) Manual next: the same switch path as a panel
        // tap, with the next row computed in setEpisodes.
        val nextId = nextEpisodeInfo?.videoId ?: return
        val next = episodes.firstOrNull { it.id == nextId } ?: return
        switchToEpisode(next)
    }

    fun playPreviousEpisode() {
        val previous = previousEpisode ?: return
        switchToEpisode(previous)
    }

    // ---- Portrait centre episode swipe ----
    // Centre (40-60% width) vertical swipe, ONLY while the
    // layout is portrait AND the video is portrait: up = next
    // episode, down = previous. Landscape/tablet-landscape/
    // square layouts, landscape/square video, movies and
    // downloads (no episode feed) are all no-ops, as are
    // panels, the opening screen, an error, locked controls,
    // PiP, timeline scrubbing and a server switch in flight.
    // The gesture layer owns slop/threshold/drag-back-cancel;
    // preview and commit re-check every guard here, and a
    // rapid second commit is latched out.
    private var lastCentreEpisodeSwipeCommitMs = 0L
    /** Engine play generation at the last committed swipe: the
     *  switch resolve keeps the old episode's snapshots (and the
     *  opening gate stays lifted on an episode switch), so a
     *  second swipe is blocked until the new play's generation
     *  actually starts, not just for the rapid latch window. */
    private var centreSwipeCommitPlayGeneration = Int.MIN_VALUE

    val centreEpisodeSwipeEnabled: Boolean
        get() = stageVisible && initialLoadCompleted && openingAnimationCompleted &&
            snapshot.playGeneration != centreSwipeCommitPlayGeneration &&
            errorMessage == null && !playerControlsLocked && !isInPip &&
            !isPanelOpen && !isScrubbingTimeline && !serverSwitching &&
            isSeries && episodes.isNotEmpty() && currentEpisodeId != null &&
            (nextEpisodeInfo != null || previousEpisode != null) &&
            layoutSize.width > 0 && layoutSize.height > layoutSize.width &&
            snapshot.displayVideoWidth > 0 &&
            snapshot.displayVideoHeight > snapshot.displayVideoWidth

    private fun centreSwipeTarget(direction: Int): PlayerEpisode? =
        if (direction > 0) {
            nextEpisodeInfo?.videoId?.let { id -> episodes.firstOrNull { it.id == id } }
        } else {
            previousEpisode
        }

    /** (TEST-D2) Send the follow-finger slide offset to the
     *  engine surface. Bridge calls from this scope run in order
     *  on the main thread, and the engine coalesces to the latest
     *  offset, so the video tracks the finger with no queue lag.
     *  (v2.11.4 F20) Coalescing now also happens HERE: one
     *  coroutine + JSONObject per pointer move queued on the
     *  Main scope during a drag. Only the latest offset is
     *  kept; a single sender loop drains it, so a fast drag
     *  costs one in-flight bridge call, not one per move.
     *  The final offset (incl. the 0f reset) is always the
     *  last value sent: the loop re-checks after every call,
     *  and a value landing during teardown re-arms the sender. */
    private val swipeOffsetLatest =
        java.util.concurrent.atomic.AtomicReference<Float?>(null)
    private val swipeSendActive =
        java.util.concurrent.atomic.AtomicBoolean(false)

    private fun sendSwipeOffset(offsetPx: Float) {
        swipeOffsetLatest.set(offsetPx)
        if (!swipeSendActive.compareAndSet(false, true)) return
        scope.launch {
            try {
                while (true) {
                    val next = swipeOffsetLatest.getAndSet(null)
                        ?: break
                    runCatching {
                        engine.call(
                            "playerSwipeOffset",
                            JSONObject().put("offsetPx", next.toDouble()),
                        )
                    }
                }
            } finally {
                swipeSendActive.set(false)
                // A move that landed while the loop was ending
                // saw the sender active and did not launch;
                // claim and send it now (never drop the last
                // offset, incl. a 0f reset).
                swipeOffsetLatest.getAndSet(null)?.let {
                    sendSwipeOffset(it)
                }
            }
        }
    }

    private fun animateSwipeOffset(targetPx: Float, durationMs: Long, springBack: Boolean) {
        // (v2.11.4 F20) Commit/spring-back supersedes any
        // not-yet-sent finger offset: a stale offset must
        // never land after the animation starts. An offset
        // already claimed by the sender loop was launched
        // before this call and still runs first (Main order).
        swipeOffsetLatest.set(null)
        scope.launch {
            runCatching {
                engine.call(
                    "playerSwipeOffset",
                    JSONObject()
                        .put("animateToPx", targetPx.toDouble())
                        .put("durationMs", durationMs)
                        .put("springBack", springBack),
                )
            }
        }
    }

    /** Live preview: the video itself slides with the finger
     *  (dyPx, 1:1 toward a real episode; resisted toward a
     *  first/last boundary) and the existing gesture pill (top
     *  centre) shows episode code + Next/Previous, grey until
     *  the drag passes the commit threshold (progress >= 1),
     *  white once releasing would commit. A boundary direction
     *  shows no pill. */
    fun showCentreEpisodeSwipePreview(direction: Int, progress: Float, dyPx: Float) {
        if (!centreEpisodeSwipeEnabled) {
            clearLiveGestureFeedback()
            sendSwipeOffset(0f)
            return
        }
        val target = centreSwipeTarget(direction)
        val heightPx = layoutSize.height.toFloat()
        if (heightPx > 0f) {
            sendSwipeOffset(
                if (target == null) {
                    dyPx * PlayerCentreEpisodeSwipeBoundaryResistance
                } else {
                    dyPx.coerceIn(-heightPx, heightPx)
                },
            )
        }
        if (target == null) {
            clearLiveGestureFeedback()
            return
        }
        val targetSeason = target.season
        val targetEpisode = target.episode
        val code = when {
            targetSeason != null && targetEpisode != null ->
                PlayerStrings.episodeCodeFull(targetSeason, targetEpisode)
            targetEpisode != null -> PlayerStrings.episodeCodeEpisodeOnly(targetEpisode)
            else -> target.title
        }
        liveGestureFeedback = GestureFeedbackState(
            message = code,
            icon = GestureFeedbackIcon.Speed,
            secondaryMessage = if (direction > 0) {
                PlayerStrings.NEXT_EPISODE
            } else {
                PlayerStrings.PREVIOUS_EPISODE
            },
            secondaryMessageColor = if (progress >= 1f) {
                Color(0xFFFFFFFF)
            } else {
                Color(0xFFA3A3A3)
            },
        )
    }

    /** Commit: the video slides fully out in the swipe
     *  direction first (from wherever the finger left it), then
     *  the ordinary episode switch runs; the engine centres the
     *  surface again on the new play while it is still gated
     *  hidden for the first frame. Any guard/latch/boundary
     *  failure springs the video back instead of switching. */
    fun commitCentreEpisodeSwipe(direction: Int) {
        clearLiveGestureFeedback()
        if (!centreEpisodeSwipeEnabled) {
            animateSwipeOffset(0f, PlayerCentreEpisodeSwipeCancelMs, springBack = true)
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastCentreEpisodeSwipeCommitMs < PlayerCentreEpisodeSwipeLatchMs) {
            animateSwipeOffset(0f, PlayerCentreEpisodeSwipeCancelMs, springBack = true)
            return
        }
        val target = centreSwipeTarget(direction)
        if (target == null) {
            animateSwipeOffset(0f, PlayerCentreEpisodeSwipeCancelMs, springBack = true)
            return
        }
        lastCentreEpisodeSwipeCommitMs = now
        centreSwipeCommitPlayGeneration = snapshot.playGeneration
        val heightPx = layoutSize.height.toFloat().takeIf { it > 0f } ?: 0f
        animateSwipeOffset(
            if (direction > 0) -heightPx else heightPx,
            PlayerCentreEpisodeSwipeExitMs,
            springBack = false,
        )
        scope.launch {
            delay(PlayerCentreEpisodeSwipeExitMs + 40L)
            // Back pressed during the slide-out, or another switch
            // already started a new play: never switch twice.
            if (!stageVisible) {
                sendSwipeOffset(0f)
                return@launch
            }
            if (snapshot.playGeneration != centreSwipeCommitPlayGeneration) return@launch
            switchToEpisode(target)
        }
    }

    /** Cancel (dragged back under the threshold, pinch took
     *  over, or the gesture was abandoned): the video springs
     *  back to centre; playback and episode are untouched. */
    fun cancelCentreEpisodeSwipe() {
        clearLiveGestureFeedback()
        animateSwipeOffset(0f, PlayerCentreEpisodeSwipeCancelMs, springBack = true)
    }

    fun dismissNextEpisode() {
        nextEpisodeDismissed = true
        showNextEpisodeCard = false
    }

    /** Open the Sources panel; fetch the list on demand when empty. */
    fun requestSourcesPanel() {
        if (sourceLinks.isEmpty()) onSourcesRequested?.invoke()
        showSourcesPanel = true
    }

    /** Server tap: re-play from that server. From the combined
     *  Quality panel it stays open and the resolution column loads
     *  the new server's renditions (2026-12-16 owner order). */
    fun selectServer(link: ZaynPlayerLink) {
        showSourcesPanel = false
        if (link.url == selectedServerUrl && !serverSwitching) return
        selectedServerUrl = link.url
        serverSwitching = true
        selectedVideoIndex = -1
        onServerSelected?.invoke(link)
    }

    /** Quality tap: open the combined panel; fetch servers on
     *  demand so the left column is real, never empty-faked. */
    fun requestQualityPanel() {
        refreshTracks()
        if (sourceLinks.isEmpty()) onSourcesRequested?.invoke()
        showQualityModal = true
    }

    // ---- Back handling: dismiss the topmost panel/modal first ----

    fun popBack(): Boolean {
        return when {
            playerControlsLocked -> { playerControlsLocked = false; true }
            showSpeedPanel -> { showSpeedPanel = false; true }
            showStreamInfo -> { showStreamInfo = false; true }
            showSubtitleModal -> { showSubtitleModal = false; true }
            showAudioModal -> { showAudioModal = false; true }
            showQualityModal -> { showQualityModal = false; true }
            showSourcesPanel -> { showSourcesPanel = false; true }
            showEpisodesPanel -> { showEpisodesPanel = false; true }
            showChaptersPanel -> { showChaptersPanel = false; true }
            else -> false
        }
    }

    fun onStageHidden() {
        stageVisible = false
        // (TEST-D2 portrait swipe) Never leave the surface
        // shifted for the next mount.
        sendSwipeOffset(0f)
    }

    /** Called when the stage rect flips visible: a new play mounts with
     *  controls shown and the loading overlay up until the first frame. */
    fun onStageVisible() {
        // Portrait-Fit one-shot for THIS mount (every open and
        // every episode switch re-enters here; same-video
        // server/quality/retry do not). Baseline = the engine
        // play generation known now, so only the new play's
        // first valid display size can consume it. A download
        // open already started playback before mounting (recent
        // playing snapshots, stage was hidden): its current
        // display size IS this mount's, so consume at once.
        val wasStageVisible = stageVisible
        playMountGeneration++
        portraitFitArmGeneration = playMountGeneration
        portraitFitArmBaselinePlayGeneration = snapshot.playGeneration
        if (!wasStageVisible && snapshot.isPlaying &&
            System.currentTimeMillis() - lastSnapshotAtMs <= 2_000L &&
            snapshot.displayVideoWidth > 0 && snapshot.displayVideoHeight > 0
        ) {
            portraitFitArmBaselinePlayGeneration = snapshot.playGeneration - 1
            maybeForcePortraitFit(
                snapshot.displayVideoWidth,
                snapshot.displayVideoHeight,
                snapshot.playGeneration,
            )
        }
        stageVisible = true
        controlsVisible = true
        // (test build 3) Only re-arm the loading overlay for a genuinely
        // new play: if a load already completed and playback is still
        // running, a transient stage re-report must not hide the video
        // behind the overlay again — no second first frame will come
        // to lift it.
        if (!initialLoadCompleted || !snapshot.isPlaying) {
            // (v2.1.41 Glass Ring) A genuinely new play restarts the
            // real-milestone percentage from the player-open step.
            // (v2.2.1) Both ready signals (first frame + playing)
            // must be earned again before the interface opens.
            resetOpeningGate()
        }
        errorMessage = null
        deadSessionLatched = false
        isEnded = false
        // (v2.1.29) A new play mount re-arms the next-episode card.
        nextEpisodeDismissed = false
        showNextEpisodeCard = false
        // (v2.5.4) A new play re-arms the skip button + lookup.
        skipIntervals = emptyList()
        skipIntervalDismissed = false
        skipFetchKey = null
        scrubbingPositionMs = null
        isScrubbingTimeline = false
        // (v2.1.53 pinch zoom) A new play starts un-zoomed.
        pinchZoom = 1f
        refreshTracks()
        // (v2.1.27 Fix 6) Fresh player settings for this play (see
        // loadPlayerSettings): gesture toggles, seek amount, saved
        // aspect ratio.
        loadPlayerSettings()
    }

    /** (v2.1.27 Fix 6) Read the player settings from the engine
     *  (`settingsGet` — the same bridge refreshTracks uses, and the
     *  only settings path this module has: :player-ui cannot depend
     *  on :app's EngineStore). Values are the stored settings with
     *  the EngineStore defaults as fallback; a failed read keeps the
     *  current values (the defaults on a first play). */
    fun loadPlayerSettings() {
        val mountGeneration = playMountGeneration
        scope.launch {
            val reply = runCatching { engine.call("settingsGet", JSONObject()) }.getOrNull() ?: return@launch
            val settings = reply.optJSONObject("data")?.optJSONObject("settings") ?: return@launch
            swipeSeekEnabled = settings.optBoolean("gSwipeSeek", true)
            swipeBVEnabled = settings.optBoolean("gSwipeBV", true)
            doubleTapSeekEnabled = settings.optBoolean("gDtSeek", true)
            doubleTapPauseEnabled = settings.optBoolean("gDtPause", false)
            holdToSpeedEnabled = settings.optBoolean("gHold2x", true)
            doubleTapSeekStepMs = (settings.optInt("seekAmt", 10).coerceIn(5, 60) * 1000).toLong()
            showVideoInfo = settings.optBoolean("showInfo", true)
            autoPlayNextEnabled = settings.optBoolean("autoPlayNext", false)
            skipIntroEnabled = settings.optBoolean("skipIntro", true)
            isBengaliUi = settings.str("appLang", "English").also { ZaynI18n.setLanguage(it) } in listOf("Bengali", "বাংলা")
            subtitleLanguageCode = subtitleCodeForSetting(settings.str("subLang", "বাংলা"))
            applySavedAspectRatio(settings.str("aspectRatio", "fill"), mountGeneration)
            // (v2.1.29) Default playback speed (playSpeed pick,
            // default "1"): applied once per play mount, even when
            // it is 1 — the engine keeps lastRate in-process, so a
            // previous session's speed must never leak into a play
            // whose default is 1x. setPlaybackSpeed applies to the
            // next media too (lastRate), so racing the resolve is
            // safe.
            val playSpeed = settings.str("playSpeed", "1").toDoubleOrNull() ?: 1.0
            engineCall("rate", playSpeed)
            // (v2.1.29) Persisted subtitle delay, restored per play.
            subtitleDelayMs = settings.optInt("subDelayMs", 0)
                .coerceIn(SUBTITLE_DELAY_MIN_MS, SUBTITLE_DELAY_MAX_MS)
            // (v2.1.29) Subtitle appearance from Settings — these
            // keys were persisted but never applied (the cue
            // renderer ran on SubtitleStyleState.DEFAULT). Panel
            // changes persist back via updateSubtitleStyle.
            subtitleStyle = subtitleStyle.copy(
                textColor = colorForSubColor(settings.str("subColor", "সাদা")),
                fontSizeSp = when (settings.str("subSize", "medium")) {
                    "small" -> 14
                    "large" -> 24
                    "xlarge" -> 30
                    else -> 18
                },
                backgroundColor = if (settings.optBoolean("subBg", false)) {
                    Color.Black.copy(alpha = 0.55f)
                } else {
                    Color.Transparent
                },
                bold = settings.optBoolean("subBold", false),
                verticalPosition = settings.str("subPosV", "bottom"),
                horizontalPosition = settings.str("subPosH", "center"),
                edgeStyle = settings.str("subStyle", "outline"),
            )
        }
    }

    /** (v2.1.27 Fix 6) Restore the saved aspect ratio: the engine
     *  already defaults to Fill (ZaynPlayer.aspectMode) while this
     *  runtime started at Fit, so the button label lied about the
     *  picture. "169" / "43" are engine-only modes with no cycle
     *  step: they are applied to the engine, and the current mode
     *  label is kept (no UI can store them any more). */
    private fun applySavedAspectRatio(ratio: String, mountGeneration: Int) {
        // A reply from a previous mount, a mount whose portrait
        // video already forced Fit, or a mount where the user
        // already tapped the resize button: the saved mode must
        // not overwrite any of those. (When the reply lands
        // before the first video size, it applies as before and
        // the portrait one-shot overrides it for portrait only;
        // the saved value itself is never rewritten.)
        if (mountGeneration != playMountGeneration) return
        if (portraitFitForcedGeneration == mountGeneration) return
        if (explicitAspectGeneration == mountGeneration) return
        val mode = when (ratio.lowercase()) {
            "fit" -> PlayerResizeMode.Fit
            "fill" -> PlayerResizeMode.Fill
            "zoom" -> PlayerResizeMode.Zoom
            "stretch" -> PlayerResizeMode.Stretch
            else -> null
        }
        if (mode != null) {
            resizeMode = mode
        }
        scope.launch {
            runCatching {
                engine.call("playerAspect", JSONObject().put("ratio", ratio.lowercase()))
            }
        }
    }

    fun setMetadata(
        title: String,
        streamTitle: String,
        providerName: String,
        releaseInfo: String?,
        seasonNumber: Int?,
        episodeNumber: Int?,
        episodeTitle: String?,
        artworkUrl: String?,
        isSeries: Boolean,
        playUrl: String = "",
    ) {
        this.playUrl = playUrl
        this.title = title
        this.streamTitle = streamTitle
        this.providerName = providerName
        this.releaseInfo = releaseInfo
        this.seasonNumber = seasonNumber
        this.episodeNumber = episodeNumber
        this.episodeTitle = episodeTitle
        this.artworkUrl = artworkUrl
        this.isSeries = isSeries
    }
}

/** Nuvio PlayerScreenRuntimeGestureActions.kt PlayerSurfaceGestureCallbacks, verbatim. */
internal data class PlayerSurfaceGestureCallbacks(
    val onSurfaceTap: State<(Offset) -> Unit>,
    val onSurfaceDoubleTap: State<(Offset) -> Unit>,
    val activateHoldToSpeed: State<() -> Unit>,
    val deactivateHoldToSpeed: State<() -> Unit>,
    val showHorizontalSeekPreview: State<(Long, Long) -> Unit>,
    val showBrightnessFeedback: State<(Float) -> Unit>,
    val showVolumeFeedback: State<(PlayerAudioLevel) -> Unit>,
    val clearLiveGestureFeedback: State<() -> Unit>,
    val revealLockedOverlay: State<() -> Unit>,
    val isHoldToSpeedGestureActive: State<Boolean>,
    val touchGesturesEnabled: State<Boolean>,
    val playerControlsLocked: State<Boolean>,
    val currentPositionMs: State<Long>,
    val currentDurationMs: State<Long>,
    val commitHorizontalSeek: State<(Long) -> Unit>,
    // (v2.1.53 pinch zoom)
    val onPinchZoom: State<(Float) -> Unit>,
    val commitPinchZoom: State<() -> Unit>,
    // Portrait centre episode swipe (direction: +1 next / -1
    // previous; preview progress 1 = past the commit threshold).
    val centreEpisodeSwipeEnabled: State<Boolean>,
    val showCentreEpisodeSwipePreview: State<(Int, Float, Float) -> Unit>,
    val commitCentreEpisodeSwipe: State<(Int) -> Unit>,
    val cancelCentreEpisodeSwipe: State<() -> Unit>,
)

/** (v2.6.5 playback) App subtitle languages Addic7ed carries
 *  (ZaynSubtitles LANG_TABLE); gu/ur/or are absent there. */
private val ADDIC7ED_APP_LANGS = setOf("en", "bn", "hi", "mr", "te", "ta", "kn", "ml")
