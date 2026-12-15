package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Toc
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * (Phase 5B native Player) Control actions row + toolbar, ported from
 * Nuvio's PlayerControlActions.kt. Party actions are gone (no Party in
 * Zayn — onPartyClick is always null from the Zayn screen). The custom
 * AppIconResource painters became Material icons (PlayerIcons).
 */
@Composable
internal fun PlayerToolbar(
    isLocked: Boolean,
    onLockToggle: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onPartyClick: (() -> Unit)? = null,
    partyActive: Boolean = false,
    onSwitchEngineClick: (() -> Unit)? = null,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.weight(1f))
        if (onSwitchEngineClick != null) {
            PlayerAction(
                description = PlayerStrings.SWITCH_ENGINE,
                icon = Icons.Rounded.SwapHoriz,
                onClick = onSwitchEngineClick,
            )
        }
        if (onPartyClick != null) {
            PlayerAction(
                description = "Party",
                icon = Icons.Rounded.Groups,
                onClick = onPartyClick,
                tint = if (partyActive) MaterialTheme.colorScheme.primary else Color.White,
            )
        }
        PlayerAction(
            description = if (isLocked) PlayerStrings.UNLOCK_CONTROLS else PlayerStrings.LOCK_CONTROLS,
            icon = if (isLocked) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
            onClick = onLockToggle,
        )
        PlayerBackButton(
            onClick = onBack,
            containerColor = Color.Transparent,
            contentColor = Color.White,
            buttonSize = 48.dp,
            iconSize = 24.dp,
            contentDescription = PlayerStrings.CLOSE_PLAYER,
        )
    }
}

@Composable
internal fun PlayerControlActions(
    playbackSnapshot: PlayerPlaybackSnapshot,
    displayedPositionMs: Long,
    showRemainingTime: Boolean,
    onRuntimeClick: () -> Unit,
    metrics: PlayerLayoutMetrics,
    resizeMode: PlayerResizeMode,
    onSubtitleClick: () -> Unit,
    onAudioClick: () -> Unit,
    onSourcesClick: (() -> Unit)?,
    onEpisodesClick: (() -> Unit)?,
    onChaptersClick: (() -> Unit)?,
    onNextEpisodeClick: (() -> Unit)?,
    onSpeedClick: () -> Unit,
    onResizeModeClick: () -> Unit,
    onQualityClick: () -> Unit,
    onOpenInExternalPlayer: (() -> Unit)?,
    onStreamInfoClick: (() -> Unit)?,
    onSubmitIntroClick: (() -> Unit)?,
    onInteraction: () -> Unit,
) {
    val actions = playerControlActions(
        playbackSnapshot = playbackSnapshot,
        resizeMode = resizeMode,
        onSubtitleClick = onSubtitleClick,
        onAudioClick = onAudioClick,
        onSourcesClick = onSourcesClick,
        onEpisodesClick = onEpisodesClick,
        onChaptersClick = onChaptersClick,
        onNextEpisodeClick = onNextEpisodeClick,
        onSpeedClick = onSpeedClick,
        onResizeModeClick = onResizeModeClick,
        onQualityClick = onQualityClick,
        onOpenInExternalPlayer = onOpenInExternalPlayer,
        onStreamInfoClick = onStreamInfoClick,
        onSubmitIntroClick = onSubmitIntroClick,
    )
    // (v2.1.30 owner order) ALL options always visible together — no
    // arrow/expand click (before: first 5 + chevron, rest hidden until
    // tapped) — and the row is centered horizontally. Button size
    // adapts so the centered row never reaches the time display at the
    // bottom-right: the time width is reserved symmetrically on both
    // sides. 48dp buttons whenever they fit (landscape phone, typical
    // 8 actions = 384dp); shrinks toward 36dp only on narrow widths
    // with many actions (11 max). No scrolling.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().padding(horizontal = PlayerTimelineContentInset),
        ) {
            val timeReserve = 124.dp
            val availableForRow = (maxWidth - timeReserve * 2).coerceAtLeast(0.dp)
            val buttonSize = if (actions.isEmpty()) {
                48.dp
            } else {
                (availableForRow / actions.size).coerceIn(36.dp, 48.dp)
            }
            Row(
                modifier = Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                actions.forEach { action ->
                    PlayerAction(
                        description = action.description,
                        onClick = {
                            onInteraction()
                            action.onClick()
                        },
                        icon = action.icon,
                        painter = action.painter,
                        iconSize = action.iconSize * (buttonSize / 48.dp),
                        buttonSize = buttonSize,
                    )
                }
            }
            Box(
                modifier = Modifier.align(Alignment.CenterEnd).height(48.dp).widthIn(min = 48.dp).clickable(
                    role = Role.Button,
                    onClickLabel = if (showRemainingTime) PlayerStrings.SHOW_ELAPSED_TIME else PlayerStrings.SHOW_REMAINING_TIME,
                    onClick = {
                        onRuntimeClick()
                        onInteraction()
                    },
                ),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(
                    text = formatPlaybackRuntime(displayedPositionMs, playbackSnapshot.durationMs, showRemainingTime),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = (metrics.timeSize.value + 2).sp),
                    color = Color.White.copy(alpha = 0.9f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PlayerAction(
    description: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    painter: Painter? = null,
    iconSize: Dp = 24.dp,
    buttonSize: Dp = 48.dp,
    tint: Color = Color.White,
) {
    // Box + clickable, not IconButton: M3 IconButton enforces a 48dp
    // minimum interactive size in layout, which would defeat the
    // adaptive buttonSize above. Same look (circular ripple, centered
    // icon) at any size.
    Box(
        modifier = Modifier
            .size(buttonSize)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (painter != null) {
            Icon(painter, description, tint = tint, modifier = Modifier.size(iconSize))
        } else if (icon != null) {
            Icon(icon, description, tint = tint, modifier = Modifier.size(iconSize))
        }
    }
}

@Composable
internal fun playerControlActions(
    playbackSnapshot: PlayerPlaybackSnapshot,
    resizeMode: PlayerResizeMode,
    onSubtitleClick: () -> Unit,
    onAudioClick: () -> Unit,
    onSourcesClick: (() -> Unit)?,
    onEpisodesClick: (() -> Unit)?,
    onChaptersClick: (() -> Unit)?,
    onNextEpisodeClick: (() -> Unit)?,
    onSpeedClick: () -> Unit,
    onResizeModeClick: () -> Unit,
    onQualityClick: () -> Unit,
    onOpenInExternalPlayer: (() -> Unit)?,
    onStreamInfoClick: (() -> Unit)?,
    onSubmitIntroClick: (() -> Unit)?,
): List<PlayerControlAction> =
    listOfNotNull(
        onNextEpisodeClick?.let {
            PlayerControlAction(
                PlayerStrings.NEXT_EPISODE, it,
                icon = Icons.Rounded.SkipNext, iconSize = 40.dp,
            )
        },
        PlayerControlAction(
            PlayerStrings.SUBTITLES, onSubtitleClick,
            icon = PlayerIcons.subtitles,
        ),
        PlayerControlAction(
            PlayerStrings.AUDIO, onAudioClick,
            icon = PlayerIcons.audio,
        ),
        // (v2.1.29 quality) Always visible, right after Audio — the
        // owner could not find any resolution option before (the old
        // video-settings action was hard-wired null at both call
        // sites). Lists Auto + the stream's real renditions.
        PlayerControlAction(
            PlayerStrings.INFO_QUALITY, onQualityClick,
            icon = Icons.Rounded.HighQuality,
        ),
        onChaptersClick?.let {
            PlayerControlAction(
                PlayerStrings.CHAPTERS, it,
                icon = Icons.AutoMirrored.Rounded.Toc,
            )
        },
        onSourcesClick?.let {
            PlayerControlAction(
                PlayerStrings.SOURCES, it,
                icon = PlayerIcons.source,
            )
        },
        onEpisodesClick?.let {
            PlayerControlAction(
                PlayerStrings.EPISODES, it,
                icon = PlayerIcons.episodes,
            )
        },
        PlayerControlAction(
            "${PlayerStrings.SPEED} ${formatPlaybackSpeedLabel(playbackSnapshot.playbackSpeed)}",
            onSpeedClick, icon = Icons.Rounded.Speed,
        ),
        PlayerControlAction(
            resizeMode.label, onResizeModeClick,
            icon = PlayerIcons.aspectRatio,
        ),
        onOpenInExternalPlayer?.let {
            PlayerControlAction(
                PlayerStrings.OPEN_EXTERNAL_PLAYER, it,
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
            )
        },
        onStreamInfoClick?.let {
            PlayerControlAction(
                PlayerStrings.STREAM_INFO, it,
                icon = Icons.Rounded.Info,
            )
        },
        onSubmitIntroClick?.let {
            PlayerControlAction(
                PlayerStrings.SUBMIT_INTRO, it,
                icon = Icons.Rounded.Flag,
            )
        },
    )

internal data class PlayerControlAction(
    val description: String,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val painter: Painter? = null,
    val iconSize: Dp = 24.dp,
)
