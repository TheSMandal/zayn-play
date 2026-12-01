package app.netlify.zaynplay.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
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
    private val engine: PlayerEngine,
    private val scope: CoroutineScope,
) {
    // ---- Playback snapshot (from the engine playerState event) ----
    var snapshot by mutableStateOf(PlayerPlaybackSnapshot())
    var isEnded by mutableStateOf(false)
    var qualityLabel by mutableStateOf("")
    var sourceLabel by mutableStateOf("")
    var audioLang by mutableStateOf<String?>(null)
    var errorMessage by mutableStateOf<String?>(null)
    var initialLoadCompleted by mutableStateOf(false)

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
    var gestureController: PlayerGestureController? = null
    var isHoldToSpeedGestureActive by mutableStateOf(false)
    private var speedBoostRestoreSpeed: Float? = null
    private var accumulatedSeekState by mutableStateOf<PlayerAccumulatedSeekState?>(null)
    private var gestureMessageJob: Job? = null
    private var accumulatedSeekResetJob: Job? = null

    // ---- Resize / speed ----
    var resizeMode by mutableStateOf(PlayerResizeMode.Fit)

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
    var selectedAudioIndex by mutableStateOf(-1)
    var selectedSubtitleIndex by mutableStateOf(-1)
    var addonSubtitles by mutableStateOf<List<AddonSubtitle>>(emptyList())
    var selectedAddonSubtitleId by mutableStateOf<String?>(null)
    var useCustomSubtitles by mutableStateOf(false)
    var isLoadingAddonSubtitles by mutableStateOf(false)
    var subtitleStyle by mutableStateOf(SubtitleStyleState.DEFAULT)
    var subtitleDelayMs by mutableStateOf(0)
    var subtitleCueText by mutableStateOf("")
    private var subtitleCueJob: Job? = null

    // ---- Panels / modals ----
    var showAudioModal by mutableStateOf(false)
    var showSubtitleModal by mutableStateOf(false)
    var showSourcesPanel by mutableStateOf(false)
    var showEpisodesPanel by mutableStateOf(false)
    var showChaptersPanel by mutableStateOf(false)
    var showStreamInfo by mutableStateOf(false)
    val isPanelOpen: Boolean
        get() = showAudioModal || showSubtitleModal || showSourcesPanel ||
            showEpisodesPanel || showChaptersPanel || showStreamInfo

    // ---- Chapters / skip / episodes / sources (empty until a feed exists) ----
    var chapters by mutableStateOf<List<PlayerChapter>>(emptyList())
    var skipIntervals by mutableStateOf<List<SkipInterval>>(emptyList())
    var skipIntervalDismissed by mutableStateOf(false)
    var nextEpisodeInfo by mutableStateOf<NextEpisodeInfo?>(null)
    var showNextEpisodeCard by mutableStateOf(false)
    var episodes by mutableStateOf<List<PlayerEpisode>>(emptyList())
    var sourceLinks by mutableStateOf<List<ZaynPlayerLink>>(emptyList())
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

    // ---- PiP ----
    var isInPip by mutableStateOf(false)

    // ---- Derived ----
    val displayedPositionMs: Long get() = scrubbingPositionMs ?: snapshot.positionMs
    val currentGestureFeedback: GestureFeedbackState? get() = liveGestureFeedback ?: gestureFeedback
    val badges: List<PlayerBadge>
        get() = if (qualityLabel.isNotBlank()) listOf(PlayerBadge(qualityLabel)) else emptyList()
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
            if (reply.optString("code") == "playback_error") {
                errorMessage = PlayerStrings.PLAYBACK_ERROR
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
        val buffering = json.optBoolean("buffering", false)
        val posMs = json.optInt("posSec", 0) * 1000L
        val durMs = json.optInt("durSec", 0) * 1000L
        val bufferedMs = json.optInt("bufferedSec", 0) * 1000L
        val rate = json.optDouble("rate", 1.0).toFloat()
        val videoW = json.optInt("videoW", 0)
        val videoH = json.optInt("videoH", 0)
        if (json.has("error") && !json.isNull("error")) {
            errorMessage = PlayerStrings.PLAYBACK_ERROR
        }
        snapshot = PlayerPlaybackSnapshot(
            isLoading = buffering,
            isOpening = !initialLoadCompleted,
            isPlaying = playing,
            isEnded = isEnded,
            durationMs = durMs,
            positionMs = posMs,
            bufferedPositionMs = bufferedMs,
            playbackSpeed = rate,
            videoWidth = videoW,
            videoHeight = videoH,
        )
        qualityLabel = json.optString("qualityLabel", "")
        sourceLabel = json.optString("source", "")
        audioLang = json.optString("audio", "").takeIf { it.isNotBlank() }
        if (playing) isEnded = false
    }

    fun onEngineEvent(type: String, data: JSONObject) {
        when (type) {
            "playerState" -> applyStateSnapshot(data)
            "playerTracksChanged" -> refreshTracks()
            "playerFirstFrame" -> initialLoadCompleted = true
            "playerEnded" -> {
                isEnded = true
                controlsVisible = !playerControlsLocked
            }
            "subtitleCues" -> onSubtitleCue(data.optString("text", ""))
        }
    }

    /** Subtitle cue text from the engine (ZaynPlayer emits subtitleCues
     *  with {text}; the page renders it in #sub-overlay — hidden while the
     *  native player is up, so Compose renders it). The style-panel delay
     *  shifts display by subtitleDelayMs (in-memory only: Zayn has no
     *  subtitle-delay engine API). */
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
        if (snapshot.isPlaying) {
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
        val nextMode = resizeMode.next()
        resizeMode = nextMode
        // ZaynPlayer.setAspectRatio accepts fit/fill/zoom/169/43
        // (ZaynPlayer.kt:801). Nuvio wins: only fit/fill/zoom cycle.
        scope.launch {
            runCatching {
                engine.call(
                    "playerAspect",
                    JSONObject().put("ratio", nextMode.name.lowercase()),
                )
            }
        }
        showGestureMessage(nextMode.label)
        controlsVisible = true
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
        // externalPlay with no app param uses the stored extApp setting
        // (ZaynEngine.kt: externalPlay reads store extApp, default VLC).
        scope.launch {
            runCatching { engine.call("externalPlay", JSONObject()) }
        }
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
        showSourcesPanel = false
        showEpisodesPanel = false
        showChaptersPanel = false
        showStreamInfo = false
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
                androidx.compose.ui.graphics.Color(0xFF6EE7A8)
            } else {
                androidx.compose.ui.graphics.Color(0xFFFF9A76)
            },
        )
    }

    fun showBrightnessFeedback(level: Float) {
        val percentage = (level.coerceIn(0f, 1f) * 100f).roundToInt()
        showGestureFeedback(
            GestureFeedbackState(
                message = PlayerStrings.brightnessLevel("$percentage%"),
                icon = GestureFeedbackIcon.Brightness,
                level = level.coerceIn(0f, 1f),
            ),
        )
    }

    fun showVolumeFeedback(level: PlayerAudioLevel) {
        val percentage = (level.fraction.coerceIn(0f, 1f) * 100f).roundToInt()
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
            currentSeekState.copy(amountMs = currentSeekState.amountMs + PlayerDoubleTapSeekStepMs)
        } else {
            PlayerAccumulatedSeekState(
                direction = direction,
                baselinePositionMs = currentPositionMs,
                amountMs = PlayerDoubleTapSeekStepMs,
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
        }
        val onSurfaceDoubleTap = rememberUpdatedState { offset: Offset ->
            if (playerControlsLocked) {
                revealLockedOverlay()
                return@rememberUpdatedState
            }
            when {
                offset.x < layoutSize.width * PlayerLeftGestureBoundary -> {
                    handleDoubleTapSeek(PlayerSeekDirection.Backward)
                }
                offset.x > layoutSize.width * PlayerRightGestureBoundary -> {
                    handleDoubleTapSeek(PlayerSeekDirection.Forward)
                }
                else -> controlsVisible = !controlsVisible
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
            touchGesturesEnabled = rememberUpdatedState(true),
            playerControlsLocked = rememberUpdatedState(playerControlsLocked),
            currentPositionMs = rememberUpdatedState(snapshot.positionMs.coerceAtLeast(0L)),
            currentDurationMs = rememberUpdatedState(snapshot.durationMs),
            commitHorizontalSeek = rememberUpdatedState { requestedPositionMs: Long ->
                seekTo(requestedPositionMs)
                clearLiveGestureFeedback()
            },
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
            if (audio == null && subs == null) return@launch
            val newAudio = mutableListOf<AudioTrack>()
            if (audio != null) {
                for (i in 0 until audio.length()) {
                    val e = audio.optJSONObject(i) ?: continue
                    newAudio += AudioTrack(
                        index = i,
                        id = e.optString("id", ""),
                        label = e.optString("label", "").takeIf { it.isNotBlank() }
                            ?: languageLabelForCode(e.optString("lang", "")),
                        language = e.optString("lang", "").takeIf { it.isNotBlank() },
                        isSelected = e.optBoolean("selected", false),
                    )
                }
            }
            val newSubs = mutableListOf<SubtitleTrack>()
            if (subs != null) {
                for (i in 0 until subs.length()) {
                    val e = subs.optJSONObject(i) ?: continue
                    newSubs += SubtitleTrack(
                        index = i,
                        id = e.optString("id", ""),
                        label = e.optString("label", "").takeIf { it.isNotBlank() }
                            ?: languageLabelForCode(e.optString("lang", "")),
                        language = e.optString("lang", "").takeIf { it.isNotBlank() },
                        isSelected = e.optBoolean("selected", false),
                    )
                }
            }
            audioTracks = newAudio
            subtitleTracks = newSubs
            newAudio.firstOrNull { it.isSelected }?.let { selectedAudioIndex = it.index }
            if (!useCustomSubtitles) {
                newSubs.firstOrNull { it.isSelected }?.let { selectedSubtitleIndex = it.index }
            }
        }
    }

    fun selectAudioTrack(index: Int) {
        val track = audioTracks.firstOrNull { it.index == index } ?: return
        selectedAudioIndex = index
        // playerControl "setAudio" {trackId, lang} (ZaynEngine.kt:5321).
        engineCallParams("setAudio") {
            put("trackId", track.id)
            put("lang", track.language ?: "")
        }
        scope.launch {
            delay(200)
            showAudioModal = false
        }
    }

    fun selectSubtitleTrack(index: Int) {
        if (index < 0) {
            selectedSubtitleIndex = -1
            selectedAddonSubtitleId = null
            useCustomSubtitles = false
            engineCall("setSubtitleOff")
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
        }
    }

    /** Fetch downloadable subtitles for the current title (bridge
     *  subtitlesSearch + subtitlesLoad, Addic7ed — ZaynEngine.kt:988-989).
     *  The search language is English until the page's subtitle-language
     *  preference is fed to the native player (see the port report). */
    fun fetchAddonSubtitles() {
        if (title.isBlank()) return
        isLoadingAddonSubtitles = true
        scope.launch {
            val reply = runCatching {
                engine.call(
                    "subtitlesSearch",
                    JSONObject().put("title", title).put("lang", "en"),
                )
            }.getOrNull()
            val rows = reply?.optJSONObject("data")?.optJSONArray("subtitles")
                ?: reply?.optJSONArray("subtitles")
            val found = mutableListOf<AddonSubtitle>()
            if (rows != null) {
                for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    val id = row.optString("id", "")
                    val url = row.optString("url", "")
                    if (id.isBlank() && url.isBlank()) continue
                    found += AddonSubtitle(
                        id = id,
                        url = url,
                        language = row.optString("lang", "en"),
                        display = row.optString("name", "").takeIf { it.isNotBlank() }
                            ?: languageLabelForCode(row.optString("lang", "en")),
                        addonName = "Addic7ed",
                    )
                }
            }
            addonSubtitles = found
            isLoadingAddonSubtitles = false
        }
    }

    /** Load a searched subtitle's text (subtitlesLoad) and attach it
     *  (playerControl setSubtitle {text, lang} — ZaynPlayer.setSubtitleText). */
    fun loadSearchedSubtitle(addon: AddonSubtitle) {
        scope.launch {
            val reply = runCatching {
                engine.call("subtitlesLoad", JSONObject().put("id", addon.id))
            }.getOrNull() ?: return@launch
            val text = reply.optJSONObject("data")?.optString("text", "")
                ?: reply.optString("text", "")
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
    }

    // (No setSubtitleStyle() function: the `var subtitleStyle` property
    // above already generates that JVM setter — an explicit fun with the
    // same signature is a platform declaration clash. Callers assign the
    // property directly.)

    // ---- Skip intro / next episode (Nuvio skip package; data-fed only) ----

    fun onSkipInterval(interval: SkipInterval) {
        val action = interval.internalSkipAction(skipIntervals, snapshot.durationMs) ?: return
        val durationMs = snapshot.durationMs
        val requestedMs = if (durationMs > 0L) action.targetMs.coerceAtMost(durationMs - 1) else action.targetMs
        seekTo(requestedMs)
        skipIntervalDismissed = true
    }

    fun playNextEpisode() {
        // No-op until the episode feed exists: Zayn's next-episode play
        // needs the episode's opaque episodeData, which the native
        // player cannot see yet (episode feed not ported in Phase 6 —
        // see the migration report).
    }

    /** Open the Sources panel; fetch the list on demand when empty. */
    fun requestSourcesPanel() {
        if (sourceLinks.isEmpty()) onSourcesRequested?.invoke()
        showSourcesPanel = true
    }

    /** Server tap in the Sources panel: close it, re-play from that server. */
    fun selectServer(link: ZaynPlayerLink) {
        showSourcesPanel = false
        onServerSelected?.invoke(link)
    }

    // ---- Back handling: dismiss the topmost panel/modal first ----

    fun popBack(): Boolean {
        return when {
            showStreamInfo -> { showStreamInfo = false; true }
            showSubtitleModal -> { showSubtitleModal = false; true }
            showAudioModal -> { showAudioModal = false; true }
            showSourcesPanel -> { showSourcesPanel = false; true }
            showEpisodesPanel -> { showEpisodesPanel = false; true }
            showChaptersPanel -> { showChaptersPanel = false; true }
            else -> false
        }
    }

    /** Called when the stage rect flips visible: a new play mounts with
     *  controls shown and the loading overlay up until the first frame. */
    fun onStageVisible() {
        controlsVisible = true
        // (test build 3) Only re-arm the loading overlay for a genuinely
        // new play: if a load already completed and playback is still
        // running, a transient stage re-report must not hide the video
        // behind the overlay again — no second first frame will come
        // to lift it.
        if (!initialLoadCompleted || !snapshot.isPlaying) {
            initialLoadCompleted = false
        }
        errorMessage = null
        isEnded = false
        scrubbingPositionMs = null
        isScrubbingTimeline = false
        refreshTracks()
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
    ) {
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
)
