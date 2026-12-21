package app.netlify.zaynplay.ui.player

import androidx.compose.ui.unit.dp

/**
 * (Phase 5B native Player) Gesture/effect constants, ported verbatim from
 * Nuvio's PlayerScreenSupport.kt. The P2P-only constants
 * (P2pInitialByteProgressMidpoint, P2pInitialNetworkStageWeight, …) and
 * p2pInitialLoadingProgress are NOT ported — Zayn has no torrent engine.
 * PendingPlayerP2pSwitch is NOT ported for the same reason.
 */
internal const val PlaybackProgressPersistIntervalMs = 60_000L
internal const val PlayerDoubleTapSeekStepMs = 10_000L
internal const val PlayerDoubleTapSeekResetDelayMs = 800L
internal const val PlayerLockedOverlayDurationMs = 2_000L
internal const val PlayerLeftGestureBoundary = 0.4f
internal const val PlayerRightGestureBoundary = 0.6f
internal const val PlayerVerticalGestureSensitivity = 0.65f
internal const val PlayerVerticalGestureTouchSlopMultiplier = 3f
internal const val PlayerVerticalGestureMinHeightFraction = 0.06f
internal const val PlayerVerticalGestureDominanceRatio = 1.2f
internal const val PlayerSeekProgressSyncDebounceMs = 700L

/** Portrait centre episode swipe: release commits only past this
 *  fraction of the layout height (activation slop is the smaller
 *  vertical-gesture slop above; dragging back under the commit
 *  threshold before release cancels). */
internal const val PlayerCentreEpisodeSwipeCommitHeightFraction = 0.16f

/** Portrait centre episode swipe: a second commit inside this
 *  window after a committed swipe is ignored (rapid-swipe latch;
 *  the episode switch's opening gate guards the rest). */
internal const val PlayerCentreEpisodeSwipeLatchMs = 800L

/** Auto-hide delay for the controls while playing (Nuvio PlayerScreenRuntimeEffects.kt:523). */
internal const val PlayerControlsAutoHideMs = 3_500L
/** Pause-metadata overlay delay after pausing (owner order 2026-12-18: 30 s, was 5 s). */
internal const val PlayerPausedOverlayDelayMs = 30_000L
/** Gesture-feedback pill lifetime (Nuvio PlayerScreenRuntimeGestureActions.kt: showGestureFeedback). */
internal const val PlayerGestureFeedbackMs = 900L

internal val PlayerSideGestureSystemEdgeExclusion = 72.dp
internal val PlayerSliderOverlayGap = 12.dp
internal val PlayerTimeRowHeight = 36.dp
internal val PlayerActionRowHeight = 50.dp

internal fun sliderOverlayBottomPadding(metrics: PlayerLayoutMetrics) =
    metrics.sliderBottomOffset +
        metrics.sliderTouchHeight +
        PlayerTimeRowHeight +
        PlayerActionRowHeight +
        PlayerSliderOverlayGap
