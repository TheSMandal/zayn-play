package app.netlify.zaynplay.ui.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * (Phase 5B native Player) The composition root — Nuvio's PlayerScreen +
 * PlayerScreenContent + PlayerScreenRuntimeUi effects, rewired to the
 * Zayn runtime. The video itself is NOT drawn here: Zayn's ExoPlayer
 * renders into the TextureView behind this ComposeView (the page's
 * stage rect leaves a transparent hole); this layer is controls +
 * overlays + subtitles + watermark only, on a transparent background.
 *
 * Effects (Nuvio PlayerScreenRuntimeEffects.kt, verbatim timings):
 * - controls auto-hide 3,500 ms after last activity while playing
 * - pause-metadata overlay after 5,000 ms paused
 * - locked overlay hides after 2,000 ms
 * - gesture feedback holds 900 ms (PlayerGestureFeedbackMs)
 * - keyboard: Space toggle, ←/→ ±10 s, ↑/↓ volume ±1/15
 * The watermark is drawn LAST so it stays above controls, panels and
 * sheets (z 95 in the WebView) and visible when controls auto-hide.
 */
@Composable
internal fun ZaynPlayerScreen(
    runtime: ZaynPlayerRuntime,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot = runtime.snapshot
    val focusRequester = remember { FocusRequester() }
    val density = LocalDensity.current

    // ---- Auto-hide (Effects.kt:523) ----
    // (2026-12-16 auto-hide fix, owner report: touch shows the menu
    // and it never hides again) Proven cause: this effect's keys did
    // not include controlsVisible and a surface tap never bumped the
    // activity tick, so after the first hide, tap-to-show never
    // re-armed the timer. Now keyed on controlsVisible + tick (tap
    // and every control interaction bump it), and it hides while
    // paused too (owner order: 3-4 s after touch), except with a
    // panel open, controls locked, scrubbing, or an error showing.
    LaunchedEffect(
        runtime.controlsVisible,
        runtime.controlsActivityTick,
        runtime.playerControlsLocked,
        runtime.isPanelOpen,
        runtime.isScrubbingTimeline,
        runtime.errorMessage,
    ) {
        if (!runtime.controlsVisible || runtime.playerControlsLocked ||
            runtime.isPanelOpen || runtime.isScrubbingTimeline ||
            runtime.errorMessage != null
        ) {
            return@LaunchedEffect
        }
        delay(PlayerControlsAutoHideMs)
        if (!runtime.playerControlsLocked && !runtime.isPanelOpen &&
            !runtime.isScrubbingTimeline && runtime.errorMessage == null
        ) {
            runtime.controlsVisible = false
        }
    }

    // ---- Pause overlay (Effects.kt:544) ----
    // (v2.6.4 owner report) Buffering/stall/recovery also has
    // isPlaying=false, so keying on isPlaying alone showed the
    // "You're watching" pause overlay ~5 s into every stall even
    // though the user never paused (playWhenReady stays true).
    // Only a genuine pause — not playing, not playWhenReady, not
    // loading — may arm the overlay.
    val genuinelyPaused = !snapshot.isPlaying && !snapshot.playWhenReady && !snapshot.isLoading
    LaunchedEffect(genuinelyPaused) {
        if (!genuinelyPaused) {
            runtime.pausedOverlayVisible = false
            return@LaunchedEffect
        }
        delay(PlayerPausedOverlayDelayMs)
        val now = runtime.snapshot
        if (!now.isPlaying && !now.playWhenReady && !now.isLoading) {
            runtime.pausedOverlayVisible = true
            // (v2.6.4 owner screenshot) Overlay title/episode lines
            // overlapped the controls' own title block. Hide controls
            // when the overlay shows; a tap wakes controls and the
            // render guard below hides the overlay meanwhile.
            runtime.controlsVisible = false
        }
    }

    // ---- Locked overlay (PlayerScreenSupport.kt: 2,000 ms) ----
    LaunchedEffect(runtime.lockedOverlayVisible) {
        if (!runtime.lockedOverlayVisible) return@LaunchedEffect
        delay(PlayerLockedOverlayDurationMs)
        runtime.lockedOverlayVisible = false
    }

    // ---- Gesture feedback hold (GestureActions.kt: 900 ms) ----
    LaunchedEffect(runtime.gestureFeedback) {
        runtime.gestureFeedback?.let { runtime.renderedGestureFeedback = it }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    // (v2.2.1 opening handoff, owner order) While the
    // server-loading (opening) screen is up, the player
    // interface does not exist yet: no controls, pause overlay,
    // subtitles or watermark are composed under it, and player
    // keys/gestures cannot pause or seek the loading attempt.
    // The gate lifts only after the ring counted to 100% on
    // first-frame + actually-playing video, so the interface
    // opens directly on playing video with no second loading
    // spinner. An error still replaces the opening screen
    // (errorMessage clears the gate).
    val openingGateActive =
        (!runtime.initialLoadCompleted || !runtime.openingAnimationCompleted) &&
            runtime.errorMessage == null

    PlayerTheme {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .focusRequester(focusRequester)
                .focusable()
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    // (v2.2.1) No pause/seek while server loading
                    // owns the screen — pausing here would strand
                    // the opening gate forever. Volume still works.
                    if (openingGateActive && event.key in listOf(
                            Key.DirectionCenter, Key.Spacebar,
                            Key.DirectionLeft, Key.DirectionRight,
                        )
                    ) {
                        return@onKeyEvent true
                    }
                    when (event.key) {
                        Key.DirectionCenter, Key.Spacebar -> {
                            runtime.togglePlayback()
                            true
                        }
                        Key.DirectionLeft -> {
                            runtime.seekBy(-runtime.doubleTapSeekStepMs)
                            true
                        }
                        Key.DirectionRight -> {
                            runtime.seekBy(runtime.doubleTapSeekStepMs)
                            true
                        }
                        Key.DirectionUp -> {
                            runtime.changeVolumeBy(1f / 15f)
                            true
                        }
                        Key.DirectionDown -> {
                            runtime.changeVolumeBy(-1f / 15f)
                            true
                        }
                        else -> false
                    }
                }
                .onSizeChanged { size: IntSize ->
                    runtime.layoutSize = size
                    runtime.metrics = PlayerLayoutMetrics.fromWidth(
                        with(density) { size.width.toDp() },
                    )
                },
        ) {
            val layoutDirection = LocalLayoutDirection.current
            val safePadding = WindowInsets.safeDrawing.asPaddingValues()
            val horizontalSafePadding = maxOf(
                safePadding.calculateLeftPadding(layoutDirection),
                safePadding.calculateRightPadding(layoutDirection),
            )
            runtime.horizontalSafePadding = horizontalSafePadding
            runtime.sliderEdgePadding = horizontalSafePadding + runtime.metrics.horizontalPadding
            runtime.overlayBottomPadding = runtime.metrics.sliderBottomOffset
            // System-gesture edge exclusion (Nuvio PlayerScreenRuntimeUi):
            // the top/bottom 72dp belong to the OS gesture zones, and the
            // left/right system-gesture insets belong to Back — a seek
            // must never start there.
            runtime.sideGestureSystemEdgeExclusionPx =
                with(density) { PlayerSideGestureSystemEdgeExclusion.toPx() }
            val systemGestures = WindowInsets.systemGestures.asPaddingValues()
            runtime.horizontalSeekSystemEdgeExclusionPx = with(density) {
                maxOf(
                    systemGestures.calculateLeftPadding(layoutDirection).toPx(),
                    systemGestures.calculateRightPadding(layoutDirection).toPx(),
                )
            }

            val gestureCallbacks = runtime.rememberSurfaceGestureCallbacks()

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .playerSurfaceTapGestures(
                        layoutSize = runtime.layoutSize,
                        // (v2.1.27 Fix 6) Double-tap / long-press are on
                        // while any of their settings is on; single tap
                        // (toggle controls) is unconditional. The
                        // per-gesture gates live in the runtime
                        // callbacks (onSurfaceDoubleTap,
                        // activateHoldToSpeed).
                        playbackGesturesEnabled = runtime.doubleTapSeekEnabled ||
                            runtime.doubleTapPauseEnabled || runtime.holdToSpeedEnabled,
                        playerControlsLockedState = rememberUpdatedState(runtime.playerControlsLocked),
                        onSurfaceTap = gestureCallbacks.onSurfaceTap,
                        onSurfaceDoubleTap = gestureCallbacks.onSurfaceDoubleTap,
                        activateHoldToSpeedState = gestureCallbacks.activateHoldToSpeed,
                        deactivateHoldToSpeedState = gestureCallbacks.deactivateHoldToSpeed,
                        revealLockedOverlayState = gestureCallbacks.revealLockedOverlay,
                    )
                    .playerSurfaceDragGestures(
                        // (v2.1.27 Fix 6) The drag controller is null
                        // while "Swipe brightness/volume" is off
                        // (runtime.dragGestureController), so a vertical
                        // side drag cannot change brightness/volume.
                        // The drag modifier as a whole is on while
                        // either swipe is on; the seek gate lives in
                        // the runtime callbacks.
                        gestureController = runtime.dragGestureController,
                        layoutSize = runtime.layoutSize,
                        // (v2.1.53 pinch zoom) Always on: pinch zoom
                        // must work even with both swipe toggles off;
                        // single-finger modes stay gated inside.
                        playbackGesturesEnabled = true,
                        sideGestureSystemEdgeExclusionPx = runtime.sideGestureSystemEdgeExclusionPx,
                        horizontalSeekSystemEdgeExclusionPx = runtime.horizontalSeekSystemEdgeExclusionPx,
                        playerControlsLockedState = gestureCallbacks.playerControlsLocked,
                        touchGesturesEnabledState = gestureCallbacks.touchGesturesEnabled,
                        isHoldToSpeedGestureActiveState = gestureCallbacks.isHoldToSpeedGestureActive,
                        currentPositionMsState = gestureCallbacks.currentPositionMs,
                        currentDurationMsState = gestureCallbacks.currentDurationMs,
                        deactivateHoldToSpeedState = gestureCallbacks.deactivateHoldToSpeed,
                        showHorizontalSeekPreviewState = gestureCallbacks.showHorizontalSeekPreview,
                        showBrightnessFeedbackState = gestureCallbacks.showBrightnessFeedback,
                        showVolumeFeedbackState = gestureCallbacks.showVolumeFeedback,
                        clearLiveGestureFeedbackState = gestureCallbacks.clearLiveGestureFeedback,
                        revealLockedOverlayState = gestureCallbacks.revealLockedOverlay,
                        commitHorizontalSeekState = gestureCallbacks.commitHorizontalSeek,
                        onPinchZoomState = gestureCallbacks.onPinchZoom,
                        commitPinchZoomState = gestureCallbacks.commitPinchZoom,
                        centreEpisodeSwipeEnabledState = gestureCallbacks.centreEpisodeSwipeEnabled,
                        showCentreEpisodeSwipePreviewState = gestureCallbacks.showCentreEpisodeSwipePreview,
                        commitCentreEpisodeSwipeState = gestureCallbacks.commitCentreEpisodeSwipe,
                        cancelCentreEpisodeSwipeState = gestureCallbacks.cancelCentreEpisodeSwipe,
                    ),
            ) {
                // ---- Controls shell ----
                if (!openingGateActive && runtime.controlsVisible && !runtime.playerControlsLocked) {
                    PlayerControlsShell(
                        title = runtime.title,
                        streamTitle = runtime.streamTitle,
                        providerName = runtime.providerName,
                        seasonNumber = runtime.seasonNumber,
                        episodeNumber = runtime.episodeNumber,
                        episodeTitle = runtime.episodeTitle,
                        playbackSnapshot = snapshot,
                        displayedPositionMs = runtime.displayedPositionMs,
                        metrics = runtime.metrics,
                        resizeMode = runtime.resizeMode,
                        isLocked = runtime.playerControlsLocked,
                        showRemainingTime = runtime.showRemainingTime,
                        onRuntimeClick = { runtime.showRemainingTime = !runtime.showRemainingTime },
                        releaseInfo = runtime.releaseInfo,
                        badges = runtime.badges,
                        onNextEpisodeClick = runtime.nextEpisodeInfo?.let { { runtime.playNextEpisode() } },
                        onInteraction = { runtime.controlsActivityTick++ },
                        activeActionId = when {
                            runtime.showSubtitleModal -> "subtitles"
                            runtime.showAudioModal -> "audio"
                            runtime.showQualityModal -> "quality"
                            runtime.showEpisodesPanel -> "episodes"
                            runtime.showChaptersPanel -> "chapters"
                            runtime.showSpeedPanel -> "speed"
                            runtime.showStreamInfo -> "info"
                            else -> null
                        },
                        onLockToggle = { runtime.lockPlayerControls() },
                        onBack = onBack,
                        onTogglePlayback = { runtime.togglePlayback() },
                        onSeekBack = { runtime.seekBy(-runtime.doubleTapSeekStepMs) },
                        onSeekForward = { runtime.seekBy(runtime.doubleTapSeekStepMs) },
                        onResizeModeClick = { runtime.cycleResizeMode() },
                        onSpeedClick = { runtime.showSpeedPanel = true },
                        onSubtitleClick = {
                            runtime.refreshTracks()
                            runtime.showSubtitleModal = true
                        },
                        onAudioClick = {
                            runtime.refreshTracks()
                            runtime.showAudioModal = true
                        },
                        onQualityClick = { runtime.requestQualityPanel() },
                        onSourcesClick = if (runtime.sourcesAvailable) {
                            { runtime.requestSourcesPanel() }
                        } else {
                            null
                        },
                        onEpisodesClick = runtime.episodes.takeIf { it.isNotEmpty() }?.let {
                            { runtime.showEpisodesPanel = true }
                        },
                        chapters = runtime.chapters,
                        onChaptersClick = runtime.chapters.takeIf { it.isNotEmpty() }?.let {
                            { runtime.showChaptersPanel = true }
                        },
                        onOpenInExternalPlayer = { runtime.openInExternalPlayer() },
                        onStreamInfoClick = if (runtime.showVideoInfo) {
                            { runtime.showStreamInfo = true }
                        } else {
                            null
                        },
                        onScrubChange = { positionMs ->
                            runtime.isScrubbingTimeline = true
                            runtime.scrubbingPositionMs = positionMs
                        },
                        onScrubFinished = { runtime.finishTimelineScrub(it) },
                        horizontalSafePadding = horizontalSafePadding,
                        foldLayout = false,
                        gestureController = runtime.gestureController,
                        onWake = { runtime.controlsVisible = true },
                    )
                }

                // ---- Pause metadata overlay ----
                if (!openingGateActive && runtime.pausedOverlayVisible && genuinelyPaused && !runtime.controlsVisible && !runtime.playerControlsLocked && !runtime.isPanelOpen) {
                    PauseMetadataOverlay(
                        title = runtime.title,
                        logo = null,
                        isEpisode = runtime.isSeries,
                        seasonNumber = runtime.seasonNumber,
                        episodeNumber = runtime.episodeNumber,
                        episodeTitle = runtime.episodeTitle,
                        pauseDescription = null,
                        providerName = runtime.providerName,
                        metrics = runtime.metrics,
                        horizontalSafePadding = horizontalSafePadding,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // ---- Playback overlays (opening / gestures / skip / next / error) ----
                PlayerPlaybackOverlays(
                    playerControlsLocked = runtime.playerControlsLocked,
                    useLegacyLayout = false,
                    lockedOverlayVisible = runtime.lockedOverlayVisible,
                    showRemainingTime = runtime.showRemainingTime,
                    playbackSnapshot = snapshot,
                    displayedPositionMs = runtime.displayedPositionMs,
                    metrics = runtime.metrics,
                    horizontalSafePadding = horizontalSafePadding,
                    onUnlock = { runtime.unlockPlayerControls() },
                    showOpeningOverlay = openingGateActive && runtime.stageVisible,
                    backdropArtwork = runtime.artworkUrl,
                    logo = null,
                    title = runtime.title,
                    onBackWithProgress = onBack,
                    // (v2.1.41 Glass Ring) Title only on the loading
                    // screen — no "Building player…" text; the ring
                    // shows the real milestone percentage instead.
                    openingProgress = runtime.openingProgress,
                    openingSession = runtime.openingSession,
                    onOpeningAnimationComplete = { runtime.completeOpeningAnimation() },
                    currentGestureFeedback = runtime.currentGestureFeedback,
                    renderedGestureFeedback = runtime.renderedGestureFeedback,
                    initialLoadCompleted = runtime.initialLoadCompleted,
                    pausedOverlayVisible = runtime.pausedOverlayVisible,
                    activeSkipInterval = runtime.activeSkipInterval,
                    skipsToPostCredits = runtime.activeSkipInterval?.let {
                        it.internalSkipAction(runtime.skipIntervals, snapshot.durationMs)?.skipsToPostCredits
                    } ?: false,
                    skipIntervalDismissed = runtime.skipIntervalDismissed,
                    controlsVisible = runtime.controlsVisible,
                    onSkipInterval = { runtime.onSkipInterval(it) },
                    onDismissSkipInterval = { runtime.skipIntervalDismissed = true },
                    sliderEdgePadding = runtime.sliderEdgePadding,
                    overlayBottomPadding = runtime.overlayBottomPadding,
                    isSeries = runtime.isSeries,
                    nextEpisodeInfo = runtime.nextEpisodeInfo,
                    showNextEpisodeCard = runtime.showNextEpisodeCard,
                    nextEpisodeAutoPlaySearching = false,
                    nextEpisodeAutoPlaySourceName = null,
                    nextEpisodeAutoPlayCountdown = null,
                    onPlayNextEpisode = { runtime.playNextEpisode() },
                    onDismissNextEpisode = { runtime.dismissNextEpisode() },
                    errorMessage = runtime.errorMessage,
                    // (v2.1.29 seek-error) Go back leaves the player;
                    // Retry re-attempts at the same position.
                    onDismissError = onBack,
                    onRetryError = { runtime.retryPlayback() },
                )

                // ---- Subtitle cue (Compose renders what the page's #sub-overlay
                //      renders in the fallback — the page overlay is hidden
                //      while the native player is up). ----
                if (!openingGateActive && runtime.subtitleCueText.isNotBlank() && !runtime.playerControlsLocked) {
                    // (v2.1.29) Cue position + edge style come from
                    // the Settings-seeded style (subPosV/subPosH/
                    // subStyle — persisted but never rendered
                    // before). Bottom keeps the exact previous
                    // placement; top/middle and left/right are the
                    // other stored choices, honoured as stored.
                    val style = runtime.subtitleStyle
                    val cueAlignment = when (style.verticalPosition) {
                        "top" -> when (style.horizontalPosition) {
                            "left" -> Alignment.TopStart
                            "right" -> Alignment.TopEnd
                            else -> Alignment.TopCenter
                        }
                        "middle" -> when (style.horizontalPosition) {
                            "left" -> Alignment.CenterStart
                            "right" -> Alignment.CenterEnd
                            else -> Alignment.Center
                        }
                        else -> when (style.horizontalPosition) {
                            "left" -> Alignment.BottomStart
                            "right" -> Alignment.BottomEnd
                            else -> Alignment.BottomCenter
                        }
                    }
                    val cueTextAlign = when (style.horizontalPosition) {
                        "left" -> TextAlign.Start
                        "right" -> TextAlign.End
                        else -> TextAlign.Center
                    }
                    val cueShadow = when (style.edgeStyle) {
                        "shadow" -> Shadow(Color.Black, Offset(2f, 2f), 4f)
                        "raised" -> Shadow(Color.Black, Offset(1f, 2f), 1f)
                        "depressed" -> Shadow(
                            Color.Black.copy(alpha = 0.6f),
                            Offset(-1f, -1f),
                            1f,
                        )
                        else -> null
                    }
                    // (v2.1.29 null-fix round, owner screenshot
                    // 2026-12-16) Bottom cues sat ~112dp up (slider
                    // offset + 96dp) even while watching with controls
                    // hidden — two-thirds down the screen. Now: low at
                    // watermark level (12dp, watermark is 10dp) while
                    // watching, lifted clear of the controls only
                    // while they are visible.
                    val cueBottomPadding by animateDpAsState(
                        targetValue = when {
                            style.verticalPosition != "bottom" -> 0.dp
                            runtime.controlsVisible ->
                                runtime.overlayBottomPadding + 96.dp
                            else -> 12.dp
                        },
                        animationSpec = tween(250),
                        label = "cueBottom",
                    )
                    Box(
                        modifier = Modifier
                            .align(cueAlignment)
                            .padding(
                                start = 24.dp,
                                end = 24.dp,
                                top = if (style.verticalPosition == "top") 48.dp else 0.dp,
                                bottom = cueBottomPadding,
                            )
                            .background(style.backgroundColor)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        if (style.edgeStyle == "outline") {
                            // Real outline: a stroked copy behind
                            // the filled cue (Compose has no text
                            // outline in one Text).
                            Text(
                                text = runtime.subtitleCueText,
                                color = style.outlineColor,
                                fontSize = style.fontSizeSp.sp,
                                fontWeight = if (style.bold) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                },
                                textAlign = cueTextAlign,
                                style = TextStyle(
                                    drawStyle = Stroke(
                                        width = with(density) { 2.dp.toPx() },
                                    ),
                                ),
                            )
                        }
                        Text(
                            text = runtime.subtitleCueText,
                            color = style.textColor,
                            fontSize = style.fontSizeSp.sp,
                            fontWeight = if (style.bold) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                            textAlign = cueTextAlign,
                            style = TextStyle(shadow = cueShadow),
                        )
                    }
                }

                // ---- Panels / modals ----
                // (v2.1.43 owner pick) Preview Design 3 bottom-right
                // popups via PlayerOverlayScaffold + PlayerSidePanel;
                // visible=flag (not if) so the close animation plays.
                PlayerOverlayScaffold(
                    visible = !openingGateActive && runtime.showAudioModal,
                    onDismiss = { runtime.showAudioModal = false },
                ) {
                    AudioTrackModal(
                        tracks = runtime.audioTracks,
                        selectedIndex = runtime.selectedAudioIndex,
                        onSelect = { runtime.selectAudioTrack(it) },
                        onDismiss = { runtime.showAudioModal = false },
                    )
                }
                PlayerOverlayScaffold(
                    visible = !openingGateActive && runtime.showQualityModal,
                    onDismiss = { runtime.showQualityModal = false },
                ) {
                    QualityModal(
                        tracks = runtime.videoTracks,
                        selectedIndex = runtime.selectedVideoIndex,
                        onSelect = { runtime.selectQualityTrack(it) },
                        onDismiss = { runtime.showQualityModal = false },
                        sources = runtime.sourceLinks,
                        sourcesLoading = runtime.sourcesLoading,
                        selectedServerUrl = runtime.selectedServerUrl,
                        serverSwitching = runtime.serverSwitching,
                        onSelectServer = { runtime.selectServer(it) },
                    )
                }
                PlayerOverlayScaffold(
                    visible = !openingGateActive && runtime.showSubtitleModal,
                    onDismiss = { runtime.showSubtitleModal = false },
                ) {
                    SubtitleModal(
                        embeddedTracks = runtime.subtitleTracks,
                        selectedSubtitleIndex = runtime.selectedSubtitleIndex,
                        addonSubtitles = runtime.addonSubtitles,
                        selectedAddonSubtitleId = runtime.selectedAddonSubtitleId,
                        isLoadingAddonSubtitles = runtime.isLoadingAddonSubtitles,
                        useCustomSubtitles = runtime.useCustomSubtitles,
                        subtitleStyle = runtime.subtitleStyle,
                        subtitleDelayMs = runtime.subtitleDelayMs,
                        onSubtitleStyleChange = { runtime.updateSubtitleStyle(it) },
                        onSubtitleDelayChange = { runtime.setSubtitleDelay(it) },
                        onSelectEmbedded = { runtime.selectSubtitleTrack(it) },
                        onSelectOff = { runtime.selectSubtitleTrack(-1) },
                        onSelectAddon = { runtime.loadSearchedSubtitle(it) },
                        onFetchAddons = { runtime.fetchAddonSubtitles() },
                        onDismiss = { runtime.showSubtitleModal = false },
                    )
                }
                // Manual mode picks its server from this panel while
                // the opening gate is still up — it is part of server
                // loading, so it is the one panel not gated.
                PlayerOverlayScaffold(
                    visible = runtime.showSourcesPanel,
                    onDismiss = { runtime.showSourcesPanel = false },
                ) {
                    PlayerSourcesPanel(
                        sources = runtime.sourceLinks,
                        loading = runtime.sourcesLoading,
                        error = runtime.sourcesError,
                        onSelect = { runtime.selectServer(it) },
                        onDismiss = { runtime.showSourcesPanel = false },
                    )
                }
                PlayerOverlayScaffold(
                    visible = !openingGateActive && runtime.showEpisodesPanel,
                    onDismiss = { runtime.showEpisodesPanel = false },
                ) {
                    PlayerEpisodesPanel(
                        episodes = runtime.episodes,
                        currentEpisodeId = runtime.currentEpisodeId,
                        onSelect = { runtime.selectEpisode(it) },
                        onDismiss = { runtime.showEpisodesPanel = false },
                    )
                }
                PlayerOverlayScaffold(
                    visible = !openingGateActive && runtime.showChaptersPanel,
                    onDismiss = { runtime.showChaptersPanel = false },
                ) {
                    PlayerChaptersPanel(
                        chapters = runtime.chapters,
                        currentPositionMs = runtime.displayedPositionMs,
                        onSelect = { runtime.selectChapter(it) },
                        onDismiss = { runtime.showChaptersPanel = false },
                    )
                }
                PlayerOverlayScaffold(
                    visible = !openingGateActive && runtime.showSpeedPanel,
                    onDismiss = { runtime.showSpeedPanel = false },
                ) {
                    PlayerSpeedPanel(
                        currentSpeed = snapshot.playbackSpeed,
                        onSelect = { runtime.selectPlaybackSpeed(it) },
                        onDismiss = { runtime.showSpeedPanel = false },
                    )
                }
                PlayerOverlayScaffold(
                    visible = !openingGateActive && runtime.showStreamInfo,
                    onDismiss = { runtime.showStreamInfo = false },
                ) {
                    StreamInfoOverlay(
                        mediaInfo = runtime.mediaInfo,
                        qualityLabel = runtime.qualityLabel,
                        sourceLabel = runtime.sourceLabel,
                        audioLang = runtime.audioLang,
                        onDismiss = { runtime.showStreamInfo = false },
                    )
                }

                // ---- THE ONE ZAYN ADDITION: watermark, drawn last. ----
                // (v2.1.23) Only once the player interface is actually
                // up: on the server loading screen the watermark must
                // NOT show. (v2.2.1) That means the whole opening
                // gate has lifted (ring at 100%, video playing), not
                // merely the first frame. Look/size/position
                // unchanged when it does show.
                if (!openingGateActive && runtime.initialLoadCompleted) {
                    // (TEST-D2 portrait fix) In portrait the bottom
                    // action row spans the full width, so the
                    // watermark at its landscape bottom corner sat
                    // ON the last action icons (Samim's TEST-D
                    // screenshot). While portrait controls are up
                    // it lifts clear above the timeline/actions
                    // stack; controls hidden (or landscape) it
                    // returns to the exact previous corner.
                    val portraitLayout = runtime.layoutSize.width > 0 &&
                        runtime.layoutSize.height > runtime.layoutSize.width
                    val watermarkBottomPadding by animateDpAsState(
                        targetValue = if (portraitLayout && runtime.controlsVisible &&
                            !runtime.playerControlsLocked
                        ) {
                            128.dp
                        } else {
                            6.dp
                        },
                        animationSpec = tween(250),
                        label = "watermarkBottom",
                    )
                    PlayerWatermark(
                        bottomPadding = watermarkBottomPadding,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }
    }
}
