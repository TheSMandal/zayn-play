package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * (Phase 5B native Player) Surface gestures, ported VERBATIM from Nuvio's
 * PlayerSurfaceGestures.kt. Gesture zones: x < 40% width = brightness,
 * x > 60% width = volume (PlayerLeftGestureBoundary /
 * PlayerRightGestureBoundary, PlayerScreenSupport.kt); centre = seek
 * (horizontal drag) / tap (toggle controls); double-tap left/right =
 * ±10 s seek; long-press = hold-to-speed 2x.
 *
 * Zayn addition: portrait-only centre episode swipe — a vertical
 * drag starting in the centre 40-60% dead zone (never the
 * brightness/volume sides) switches episode (up = next, down =
 * previous) when the runtime enables it (portrait layout AND
 * portrait video, series with episodes, no panel/opening/error/
 * lock/PiP). Same activation slop and dominance ratio as the
 * side vertical gestures. The video slides with the finger in
 * real time; release past the commit threshold (or a fast flick
 * in the drag direction) slides it out and switches episode,
 * dragging back under the threshold springs it back to centre.
 * Pinch and hold-to-speed abandon it exactly as they abandon
 * seek/BV (pinch springs the video back too).
 */
internal fun Modifier.playerSurfaceTapGestures(
    layoutSize: IntSize,
    playbackGesturesEnabled: Boolean,
    playerControlsLockedState: State<Boolean>,
    onSurfaceTap: State<(Offset) -> Unit>,
    onSurfaceDoubleTap: State<(Offset) -> Unit>,
    activateHoldToSpeedState: State<() -> Unit>,
    deactivateHoldToSpeedState: State<() -> Unit>,
    revealLockedOverlayState: State<() -> Unit>,
): Modifier =
    pointerInput(layoutSize, playbackGesturesEnabled) {
        detectTapGestures(
            onPress = {
                tryAwaitRelease()
                deactivateHoldToSpeedState.value()
            },
            onTap = { offset -> onSurfaceTap.value(offset) },
            onDoubleTap = if (playbackGesturesEnabled) {
                { offset -> onSurfaceDoubleTap.value(offset) }
            } else null,
            onLongPress = if (playbackGesturesEnabled) {
                {
                    if (playerControlsLockedState.value) {
                        revealLockedOverlayState.value()
                    } else {
                        activateHoldToSpeedState.value()
                    }
                }
            } else null,
        )
    }

internal fun Modifier.playerSurfaceDragGestures(
    gestureController: PlayerGestureController?,
    layoutSize: IntSize,
    playbackGesturesEnabled: Boolean,
    sideGestureSystemEdgeExclusionPx: Float,
    horizontalSeekSystemEdgeExclusionPx: Float = 0f,
    playerControlsLockedState: State<Boolean>,
    touchGesturesEnabledState: State<Boolean>,
    isHoldToSpeedGestureActiveState: State<Boolean>,
    currentPositionMsState: State<Long>,
    currentDurationMsState: State<Long>,
    deactivateHoldToSpeedState: State<() -> Unit>,
    showHorizontalSeekPreviewState: State<(Long, Long) -> Unit>,
    showBrightnessFeedbackState: State<(Float) -> Unit>,
    showVolumeFeedbackState: State<(PlayerAudioLevel) -> Unit>,
    clearLiveGestureFeedbackState: State<() -> Unit>,
    revealLockedOverlayState: State<() -> Unit>,
    commitHorizontalSeekState: State<(Long) -> Unit>,
    // (v2.1.53 pinch zoom) Two-finger pinch steps + final commit.
    onPinchZoomState: State<(Float) -> Unit>,
    commitPinchZoomState: State<() -> Unit>,
    // Portrait centre episode swipe (runtime-guarded).
    centreEpisodeSwipeEnabledState: State<Boolean>,
    showCentreEpisodeSwipePreviewState: State<(Int, Float, Float) -> Unit>,
    commitCentreEpisodeSwipeState: State<(Int) -> Unit>,
    cancelCentreEpisodeSwipeState: State<() -> Unit>,
): Modifier =
    pointerInput(
        gestureController,
        layoutSize,
        sideGestureSystemEdgeExclusionPx,
        horizontalSeekSystemEdgeExclusionPx,
        playbackGesturesEnabled,
    ) {
        if (!playbackGesturesEnabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            if (playerControlsLockedState.value) {
                return@awaitEachGesture
            }
            // (v2.1.53 pinch zoom) Swipe toggles off must not kill
            // pinch zoom: single-finger modes stay gated below, the
            // two-finger path always runs.
            val singleFingerEnabled = touchGesturesEnabledState.value
            val controller = gestureController
            val width = size.width.toFloat().takeIf { it > 0f } ?: return@awaitEachGesture
            val height = size.height.toFloat().takeIf { it > 0f } ?: return@awaitEachGesture
            val sideGestureEdgeExclusionPx = sideGestureSystemEdgeExclusionPx
                .coerceAtMost(height * 0.25f)
            val isInSideGestureSystemEdge =
                down.position.y <= sideGestureEdgeExclusionPx ||
                    down.position.y >= height - sideGestureEdgeExclusionPx
            // A swipe that starts inside the system back gesture zone belongs to the OS.
            // Starting a seek there would fight the back gesture and, when the system
            // cancels the touch stream, the seek would still be committed on "release".
            val backGestureEdgePx = horizontalSeekSystemEdgeExclusionPx.coerceAtMost(width * 0.25f)
            val isInBackGestureEdge = backGestureEdgePx > 0f &&
                (down.position.x <= backGestureEdgePx || down.position.x >= width - backGestureEdgePx)
            val region = when {
                isInSideGestureSystemEdge -> null
                down.position.x < width * PlayerLeftGestureBoundary -> PlayerSideGesture.Brightness
                down.position.x > width * PlayerRightGestureBoundary -> PlayerSideGesture.Volume
                else -> null
            }
            // Centre dead zone (40-60% width): the ONLY start
            // zone for the portrait episode swipe. System edges
            // (top/bottom shade, side back gesture) never start
            // it, and the runtime guard decides portrait/series/
            // panel/opening/error/lock/PiP eligibility.
            val centreEpisodeSwipeCandidate =
                centreEpisodeSwipeEnabledState.value &&
                    !isInSideGestureSystemEdge &&
                    !isInBackGestureEdge &&
                    down.position.x >= width * PlayerLeftGestureBoundary &&
                    down.position.x <= width * PlayerRightGestureBoundary
            val centreEpisodeSwipeCommitPx = maxOf(
                height * PlayerCentreEpisodeSwipeCommitHeightFraction,
                viewConfiguration.touchSlop * PlayerVerticalGestureTouchSlopMultiplier,
            )
            val centreEpisodeSwipeActivationPx = maxOf(
                viewConfiguration.touchSlop * PlayerVerticalGestureTouchSlopMultiplier,
                height * PlayerVerticalGestureMinHeightFraction,
            )

            val initialBrightness = if (region == PlayerSideGesture.Brightness) {
                controller?.currentBrightness()
            } else {
                null
            }
            val initialVolume = if (region == PlayerSideGesture.Volume) {
                controller?.currentVolume()
            } else {
                null
            }

            var totalDx = 0f
            var totalDy = 0f
            // (TEST-D2 portrait swipe) Smoothed finger velocity
            // (px/s) for the flick-to-commit release.
            var velocityYPxPerSec = 0f
            var lastMoveUptimeMs = down.uptimeMillis
            var gestureMode: PlayerGestureMode? = null
            // (v2.1.53 pinch zoom) Once a second finger lands the
            // gesture is a pinch: the single-finger seek/BV mode is
            // abandoned WITHOUT committing (before, the pinch was
            // read as a first-finger drag — zoom never moved and a
            // stray seek/volume jump could fire on release).
            var pinchActive = false
            var lastPinchDistance = 0f
            var verticalGestureActivationDy = 0f
            val horizontalSeekBaselineMs = currentPositionMsState.value
            var horizontalSeekPreviewMs = horizontalSeekBaselineMs

            while (true) {
                val event = awaitPointerEvent()
                // (v2.1.53 pinch zoom) Two pressed pointers = pinch.
                val pressed = event.changes.filter { it.pressed }
                if (pressed.size >= 2) {
                    if (!pinchActive) {
                        pinchActive = true
                        // (TEST-D2) Pinch abandoning a centre swipe
                        // springs the video back to centre.
                        if (gestureMode == PlayerGestureMode.CentreEpisodeSwipe) {
                            cancelCentreEpisodeSwipeState.value()
                        }
                        gestureMode = null
                        deactivateHoldToSpeedState.value()
                        clearLiveGestureFeedbackState.value()
                        lastPinchDistance = 0f
                    }
                    val a = pressed[0].position
                    val b = pressed[1].position
                    val distance = (a - b).getDistance()
                    if (lastPinchDistance > 0f && distance > 0f) {
                        onPinchZoomState.value(distance / lastPinchDistance)
                    }
                    if (distance > 0f) lastPinchDistance = distance
                    event.changes.forEach { it.consume() }
                    continue
                }
                if (pinchActive) {
                    // Fingers back to one/none: the pinch is over.
                    // Never fall through into a drag with the
                    // remaining finger — wait for full release.
                    event.changes.forEach { it.consume() }
                    if (pressed.isEmpty()) break
                    continue
                }
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break

                val delta = change.position - change.previousPosition
                totalDx += delta.x
                totalDy += delta.y
                val moveDtMs = change.uptimeMillis - lastMoveUptimeMs
                if (moveDtMs > 0L) {
                    val instantVelocity = delta.y * 1000f / moveDtMs.toFloat()
                    velocityYPxPerSec =
                        velocityYPxPerSec * 0.65f + instantVelocity * 0.35f
                    lastMoveUptimeMs = change.uptimeMillis
                }

                if (gestureMode == null) {
                    val holdToSpeedActive = isHoldToSpeedGestureActiveState.value
                    val verticalGestureActivationSlop = maxOf(
                        viewConfiguration.touchSlop * PlayerVerticalGestureTouchSlopMultiplier,
                        height * PlayerVerticalGestureMinHeightFraction,
                    )
                    val horizontalDominant =
                        singleFingerEnabled &&
                            !holdToSpeedActive &&
                            !isInBackGestureEdge &&
                            abs(totalDx) > viewConfiguration.touchSlop &&
                            abs(totalDx) > abs(totalDy)
                    val verticalDominant =
                        singleFingerEnabled &&
                            !holdToSpeedActive &&
                            abs(totalDy) > verticalGestureActivationSlop &&
                            abs(totalDy) > abs(totalDx) * PlayerVerticalGestureDominanceRatio
                    // Centre episode swipe is its own gesture (not
                    // seek, not brightness/volume), so the swipe
                    // toggles do not gate it; the runtime guard
                    // above does. Hold-to-speed already active
                    // (long-press first) blocks it, as for seek/BV.
                    val centreVerticalDominant =
                        centreEpisodeSwipeCandidate &&
                            !holdToSpeedActive &&
                            abs(totalDy) > verticalGestureActivationSlop &&
                            abs(totalDy) > abs(totalDx) * PlayerVerticalGestureDominanceRatio

                    gestureMode = when {
                        horizontalDominant -> {
                            deactivateHoldToSpeedState.value()
                            PlayerGestureMode.HorizontalSeek
                        }

                        centreVerticalDominant -> {
                            deactivateHoldToSpeedState.value()
                            PlayerGestureMode.CentreEpisodeSwipe
                        }

                        verticalDominant && region == PlayerSideGesture.Brightness && initialBrightness != null -> {
                            verticalGestureActivationDy = totalDy
                            PlayerGestureMode.Brightness
                        }

                        verticalDominant && region == PlayerSideGesture.Volume && initialVolume != null -> {
                            verticalGestureActivationDy = totalDy
                            PlayerGestureMode.Volume
                        }

                        else -> null
                    }

                    if (gestureMode == null) {
                        // A moving finger is not a press-and-hold. Consuming the movement
                        // cancels the pending long press in playerSurfaceTapGestures, so a
                        // slow system back swipe from the edge does not trigger 2x speed.
                        val touchSlop = viewConfiguration.touchSlop
                        if ((singleFingerEnabled || centreEpisodeSwipeCandidate) &&
                            !holdToSpeedActive &&
                            totalDx * totalDx + totalDy * totalDy > touchSlop * touchSlop
                        ) {
                            change.consume()
                        }
                        continue
                    }
                }

                when (gestureMode) {
                    PlayerGestureMode.HorizontalSeek -> {
                        val sensitivitySeconds = when {
                            currentDurationMsState.value >= 3_600_000L -> 120f
                            currentDurationMsState.value >= 1_800_000L -> 90f
                            else -> 60f
                        }
                        val previewOffsetMs =
                            ((totalDx / width) * sensitivitySeconds * 1000f).roundToLong()
                        val unclampedPreviewMs = horizontalSeekBaselineMs + previewOffsetMs
                        horizontalSeekPreviewMs = currentDurationMsState.value
                            .takeIf { it > 0L }
                            ?.let { durationMs ->
                                unclampedPreviewMs.coerceIn(0L, durationMs)
                            }
                            ?: unclampedPreviewMs.coerceAtLeast(0L)
                        showHorizontalSeekPreviewState.value(
                            horizontalSeekPreviewMs,
                            horizontalSeekBaselineMs,
                        )
                    }

                    PlayerGestureMode.Brightness -> {
                        val activeTotalDy = totalDy - verticalGestureActivationDy
                        val gestureDeltaFraction =
                            (-activeTotalDy / height) * PlayerVerticalGestureSensitivity
                        controller?.setBrightness((initialBrightness ?: 0f) + gestureDeltaFraction)
                            ?.let(showBrightnessFeedbackState.value)
                    }

                    PlayerGestureMode.Volume -> {
                        val activeTotalDy = totalDy - verticalGestureActivationDy
                        val gestureDeltaFraction =
                            (-activeTotalDy / height) * PlayerVerticalGestureSensitivity
                        controller?.setVolume((initialVolume?.fraction ?: 0f) + gestureDeltaFraction)
                            ?.let(showVolumeFeedbackState.value)
                    }

                    PlayerGestureMode.CentreEpisodeSwipe -> {
                        // Up (dy < 0) = next, down = previous.
                        // The video slides with the CURRENT drag
                        // (totalDy), so dragging back (or reversing)
                        // moves it back and un-arms the commit
                        // before release.
                        showCentreEpisodeSwipePreviewState.value(
                            if (totalDy < 0f) 1 else -1,
                            abs(totalDy) / centreEpisodeSwipeCommitPx,
                            totalDy,
                        )
                    }
                }
                change.consume()
            }

            if (pinchActive) {
                commitPinchZoomState.value()
            } else if (gestureMode == PlayerGestureMode.HorizontalSeek && !isHoldToSpeedGestureActiveState.value) {
                commitHorizontalSeekState.value(horizontalSeekPreviewMs)
                clearLiveGestureFeedbackState.value()
            } else if (gestureMode == PlayerGestureMode.CentreEpisodeSwipe &&
                !isHoldToSpeedGestureActiveState.value
            ) {
                // Commit past the distance threshold at RELEASE,
                // or on a fast flick in the drag direction past
                // the activation slop. Dragging back under the
                // threshold (however far the drag once went) or
                // flicking back cancels: the video springs back
                // to centre and no episode switch happens.
                val flickCommit = abs(totalDy) > centreEpisodeSwipeActivationPx &&
                    abs(velocityYPxPerSec) >= PlayerCentreEpisodeSwipeFlingVelocityPxPerSec &&
                    (velocityYPxPerSec < 0f) == (totalDy < 0f)
                if (abs(totalDy) >= centreEpisodeSwipeCommitPx || flickCommit) {
                    commitCentreEpisodeSwipeState.value(if (totalDy < 0f) 1 else -1)
                } else {
                    cancelCentreEpisodeSwipeState.value()
                }
            }
        }
    }
