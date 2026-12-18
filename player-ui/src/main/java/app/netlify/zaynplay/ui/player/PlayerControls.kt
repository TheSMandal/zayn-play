package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.LayoutDirection

/**
 * (Phase 5B native Player) Controls shell, ported from Nuvio's
 * PlayerControls.kt — the MODERN layout path only. Adaptations:
 * - The legacy layout (useLegacyPlayerLayout: PlayerHeader,
 *   ProgressControls, PlayerSeekBar) is NOT ported: it is a Nuvio
 *   opt-in setting with no Zayn equivalent, and the modern layout is
 *   Nuvio's current default. (UNPROVEN: the default value of
 *   useLegacyPlayerLayout was not verified in Nuvio's settings store —
 *   if Nuvio defaults to legacy, this port shows the modern layout.)
 * - ParentalGuideOverlay is NOT ported: Zayn has no parental-guide feed.
 * - Party / engine-switch / video-settings (iOS) / submit-intro actions
 *   are gone: no Party, no second engine, no iOS video settings, no
 *   IntroDb API key in Zayn. Their slots are null from the Zayn screen.
 * - AppIconResource painters became Material icons (PlayerIcons);
 *   nuvioTypeScale became MaterialTheme.typography; the loading
 *   indicator is PlayerLoadingIndicator.
 */
@Composable
internal fun PlayerControlsShell(
    title: String,
    streamTitle: String,
    providerName: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    episodeTitle: String?,
    playbackSnapshot: PlayerPlaybackSnapshot,
    displayedPositionMs: Long,
    metrics: PlayerLayoutMetrics,
    resizeMode: PlayerResizeMode,
    isLocked: Boolean,
    showRemainingTime: Boolean = false,
    onRuntimeClick: () -> Unit = {},
    releaseInfo: String? = null,
    badges: List<PlayerBadge> = emptyList(),
    hideDetails: Boolean = false,
    onNextEpisodeClick: (() -> Unit)? = null,
    onInteraction: () -> Unit = {},
    showPlaybackControls: Boolean = true,
    onLockToggle: () -> Unit,
    onBack: () -> Unit,
    onTogglePlayback: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onResizeModeClick: () -> Unit,
    onSpeedClick: () -> Unit,
    onSubtitleClick: () -> Unit,
    onAudioClick: () -> Unit,
    onQualityClick: () -> Unit,
    onSourcesClick: (() -> Unit)? = null,
    onEpisodesClick: (() -> Unit)? = null,
    chapters: List<PlayerChapter> = emptyList(),
    onChaptersClick: (() -> Unit)? = null,
    onOpenInExternalPlayer: (() -> Unit)? = null,
    onStreamInfoClick: (() -> Unit)? = null,
    onScrubChange: (Long) -> Unit,
    onScrubFinished: (Long) -> Unit,
    horizontalSafePadding: Dp,
    modifier: Modifier = Modifier,
    foldLayout: Boolean = false,
    gestureController: PlayerGestureController? = null,
    onWake: () -> Unit = {},
    activeActionId: String? = null,
) {
    if (foldLayout) {
        FoldControls(
            title = title,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeTitle = episodeTitle,
            playbackSnapshot = playbackSnapshot,
            displayedPositionMs = displayedPositionMs,
            badges = badges,
            resizeMode = resizeMode,
            showRemainingTime = showRemainingTime,
            onRuntimeClick = onRuntimeClick,
            onInteraction = onInteraction,
            onBack = onBack,
            onLockToggle = onLockToggle,
            onNextEpisodeClick = onNextEpisodeClick,
            onTogglePlayback = onTogglePlayback,
            onSeekBack = onSeekBack,
            onSeekForward = onSeekForward,
            onScrubChange = onScrubChange,
            onScrubFinished = onScrubFinished,
            onSubtitleClick = onSubtitleClick,
            onAudioClick = onAudioClick,
            onQualityClick = onQualityClick,
            onSourcesClick = onSourcesClick,
            onEpisodesClick = onEpisodesClick,
            onChaptersClick = onChaptersClick,
            chapters = chapters,
            onSpeedClick = onSpeedClick,
            onResizeModeClick = onResizeModeClick,
            onOpenInExternalPlayer = onOpenInExternalPlayer,
            onStreamInfoClick = onStreamInfoClick,
            gestureController = gestureController,
            activeActionId = activeActionId,
            dimmed = !showPlaybackControls,
            onWake = onWake,
            horizontalSafePadding = horizontalSafePadding,
            modifier = modifier,
        )
        return
    }
    val density = LocalDensity.current
    var timelineHeight by remember { mutableStateOf(0.dp) }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val centerControlHeight = metrics.playIconSize + maxOf(metrics.playButtonPadding, metrics.sideButtonPadding) * 2
        val centerBottomPadding = maxOf(
            metrics.centerLift,
            timelineHeight * 2 + centerControlHeight + 16.dp - maxHeight,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.7f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.8f),
                        ),
                    ),
                ),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = horizontalSafePadding),
        ) {
            if (showPlaybackControls) {
                PlayerToolbar(
                    isLocked = isLocked,
                    onLockToggle = onLockToggle,
                    onBack = onBack,
                    onPartyClick = null,
                    onSwitchEngineClick = null,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.safeContent.only(WindowInsetsSides.Top))
                        .padding(horizontal = metrics.horizontalPadding, vertical = metrics.verticalPadding / 4),
                )
            }

            if (showPlaybackControls) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Ltr,
                ) {
                    CenterControls(
                        snapshot = playbackSnapshot,
                        metrics = metrics,
                        onSeekBack = {
                            onInteraction()
                            onSeekBack()
                        },
                        onSeekForward = {
                            onInteraction()
                            onSeekForward()
                        },
                        onTogglePlayback = {
                            onInteraction()
                            onTogglePlayback()
                        },
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(bottom = centerBottomPadding),
                    )
                }
            }

            if (showPlaybackControls) {
                Column(
                    modifier = Modifier
                        .onSizeChanged { size -> timelineHeight = with(density) { size.height.toDp() } }
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(playerTimelineBottomInsets(metrics))
                        .padding(horizontal = metrics.horizontalPadding),
                ) {
                    if (!hideDetails) {
                        PlayerTimelineDetails(
                            title = title,
                            seasonNumber = seasonNumber,
                            episodeNumber = episodeNumber,
                            episodeTitle = episodeTitle,
                            releaseInfo = releaseInfo,
                            metrics = metrics,
                            badges = badges,
                        )
                    }
                    PlayerChapterTitle(chapters = chapters, positionMs = displayedPositionMs)
                    PlayerTimeline(
                        snapshot = playbackSnapshot,
                        displayedPositionMs = displayedPositionMs,
                        onScrubChange = onScrubChange,
                        onScrubFinished = {
                            onInteraction()
                            onScrubFinished(it)
                        },
                        chapters = chapters,
                    )
                    PlayerControlActions(
                        playbackSnapshot = playbackSnapshot,
                        displayedPositionMs = displayedPositionMs,
                        showRemainingTime = showRemainingTime,
                        onRuntimeClick = onRuntimeClick,
                        metrics = metrics,
                        resizeMode = resizeMode,
                        onSubtitleClick = onSubtitleClick,
                        onAudioClick = onAudioClick,
                        onQualityClick = onQualityClick,
                        onSourcesClick = onSourcesClick,
                        onEpisodesClick = onEpisodesClick,
                        onChaptersClick = onChaptersClick,
                        onNextEpisodeClick = onNextEpisodeClick,
                        onSpeedClick = onSpeedClick,
                        onResizeModeClick = onResizeModeClick,
                        onOpenInExternalPlayer = onOpenInExternalPlayer,
                        onStreamInfoClick = onStreamInfoClick,
                        onSubmitIntroClick = null,
                        onInteraction = onInteraction,
                        activeActionId = activeActionId,
                    )
                }
            }
        }
    }
}

@Composable
private fun CenterControls(
    snapshot: PlayerPlaybackSnapshot,
    metrics: PlayerLayoutMetrics,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onTogglePlayback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(maxOf(metrics.centerGap, 48.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SideControlButton(
            icon = PlayerIcons.rew10,
            contentDescription = PlayerStrings.SEEK_BACK_10,
            metrics = metrics,
            onClick = onSeekBack,
        )
        PlayPauseControlButton(
            isPlaying = snapshot.isPlaying,
            isBuffering = snapshot.isLoading,
            metrics = metrics,
            onClick = onTogglePlayback,
        )
        SideControlButton(
            icon = PlayerIcons.fwd10,
            contentDescription = PlayerStrings.SEEK_FORWARD_10,
            metrics = metrics,
            onClick = onSeekForward,
        )
    }
}

@Composable
private fun SideControlButton(
    icon: ImageVector,
    contentDescription: String,
    metrics: PlayerLayoutMetrics,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            // (v2.1.42 Smoked Black) centre seek buttons sit in the
            // same smoked glass circle as every other player button.
            .clip(CircleShape)
            .background(ZaynPlayerTokens.glassBrush(), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
            .size(maxOf(64.dp, metrics.playIconSize + 26.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(maxOf(64.dp, metrics.playIconSize + 26.dp) * 0.55f),
        )
    }
}

@Composable
internal fun PlayPauseControlButton(
    isPlaying: Boolean,
    isBuffering: Boolean,
    metrics: PlayerLayoutMetrics,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(ZaynPlayerTokens.glassBrush(), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
            .size(maxOf(80.dp, metrics.playIconSize + 34.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (isBuffering) {
            PlayerLoadingIndicator(
                modifier = Modifier.size(maxOf(80.dp, metrics.playIconSize + 34.dp) * 0.46f),
            )
        } else {
            Icon(
                imageVector = if (isPlaying) PlayerIcons.pause else PlayerIcons.play,
                contentDescription = if (isPlaying) {
                    PlayerStrings.PAUSE
                } else {
                    PlayerStrings.PLAY
                },
                tint = Color.White,
                modifier = Modifier.size(maxOf(80.dp, metrics.playIconSize + 34.dp) * 0.46f),
            )
        }
    }
}

@Composable
internal fun LockedPlayerOverlay(
    playbackSnapshot: PlayerPlaybackSnapshot,
    displayedPositionMs: Long,
    metrics: PlayerLayoutMetrics,
    horizontalSafePadding: Dp,
    onUnlock: () -> Unit,
    useLegacyLayout: Boolean = false,
    showRemainingTime: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.72f),
                        ),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(86.dp)
                    .clip(CircleShape)
                    // (v2.1.43 owner order) Glass like every other
                    // player button — never a white fill.
                    .background(ZaynPlayerTokens.glassBrush(), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                    .clickable(onClick = onUnlock),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = PlayerIcons.unlock,
                    contentDescription = PlayerStrings.UNLOCK_CONTROLS,
                    tint = Color.White,
                    modifier = Modifier.size(38.dp),
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = PlayerStrings.TAP_TO_UNLOCK,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White.copy(alpha = 0.92f),
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = horizontalSafePadding + metrics.horizontalPadding)
                .padding(bottom = metrics.sliderBottomOffset),
        ) {
            PlayerTimeline(
                snapshot = playbackSnapshot,
                displayedPositionMs = displayedPositionMs,
                onScrubChange = {},
                onScrubFinished = {},
                enabled = false,
            )
            Text(
                text = formatPlaybackRuntime(displayedPositionMs, playbackSnapshot.durationMs, showRemainingTime),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = (metrics.timeSize.value + 2).sp),
                color = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}
