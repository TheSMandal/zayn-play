package app.netlify.zaynplay.ui.player

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
    // (2026-12-16 owner order) External player + Info moved back to
    // the bottom options row; the top row keeps Lock + Back only.
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.weight(1f))
        if (onSwitchEngineClick != null) {
            PlayerAction(
                description = PlayerStrings.SWITCH_ENGINE,
                icon = Icons.Outlined.SwapHoriz,
                onClick = onSwitchEngineClick,
            )
        }
        if (onPartyClick != null) {
            PlayerAction(
                description = "Party",
                icon = Icons.Outlined.Groups,
                onClick = onPartyClick,
                tint = if (partyActive) MaterialTheme.colorScheme.primary else Color.White,
            )
        }
        PlayerAction(
            description = if (isLocked) PlayerStrings.UNLOCK_CONTROLS else PlayerStrings.LOCK_CONTROLS,
            icon = if (isLocked) PlayerIcons.unlock else PlayerIcons.lock,
            onClick = onLockToggle,
            iconSize = 25.dp,
            buttonSize = 46.dp,
            glassCircle = true,
        )
        PlayerBackButton(
            onClick = onBack,
            containerColor = Color.Black.copy(alpha = 0.55f),
            contentColor = Color.White,
            buttonSize = 46.dp,
            iconSize = 25.dp,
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
    activeActionId: String? = null,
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
    // (v2.1.43 owner order) No button ever turns white on tap or
    // while its popup is open — every button stays smoked glass
    // like the others. Press feedback is the preview scale(.88).
    // activeActionId is kept for call-site compatibility.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().padding(horizontal = PlayerTimelineContentInset),
        ) {
            // (v2.3.9 owner) Portrait-mode play (portrait videos
            // only): at phone portrait width the landscape layout
            // cannot fit — the symmetric 124dp time reserve left
            // ~70dp for the row and the 36dp button floor
            // overflowed both edges. Narrow widths (<600dp, never
            // a landscape phone) drop the reserve, shrink buttons
            // to fit the full width, and put the time on its own
            // right-aligned line above the row. Landscape layout
            // below is byte-for-byte the previous behaviour.
            val narrow = maxWidth < 600.dp
            val timeReserve = if (narrow) 0.dp else 124.dp
            // (v2.1.38 owner) Comfortable gaps between the bottom
            // buttons — 8dp felt cramped; 16dp reads professional.
            // Adaptive buttonSize below still shrinks on narrow
            // widths so the centred row never reaches the time.
            val buttonGap = if (narrow) 6.dp else 9.dp
            val availableForRow = (maxWidth - timeReserve * 2).coerceAtLeast(0.dp)
            val buttonSize = if (actions.isEmpty()) {
                44.dp
            } else {
                ((availableForRow - buttonGap * (actions.size - 1)) / actions.size)
                    .coerceIn(if (narrow) 24.dp else 36.dp, 44.dp)
            }
            val actionsRow: @Composable () -> Unit = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(buttonGap),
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
                            iconSize = buttonSize * 0.55f,
                            buttonSize = buttonSize,
                            glassCircle = true,
                        )
                    }
                }
            }
            val timeDisplay: @Composable () -> Unit = {
                Box(
                    modifier = Modifier.height(if (narrow) 32.dp else 48.dp)
                        .widthIn(min = 48.dp).clickable(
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
            if (narrow) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                            timeDisplay()
                        }
                    }
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        actionsRow()
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.align(Alignment.Center)) {
                        actionsRow()
                    }
                    Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                        timeDisplay()
                    }
                }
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
    // glassCircle = circular smoked-glass button (options row +
    // toolbar lock). (v2.1.43 owner order) There is no white
    // active/selected fill any more: tapped or popup-open, the
    // button stays transparent smoked glass like every other.
    glassCircle: Boolean = false,
) {
    // Box + clickable, not IconButton: M3 IconButton enforces a 48dp
    // minimum interactive size in layout, which would defeat the
    // adaptive buttonSize above. Same look (circular ripple, centered
    // icon) at any size.
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressAnim by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 700f),
        label = "playerActionPress",
    )
    // Preview press scale(.88) as a graphicsLayer scale: layout
    // (centering, gaps, time clearance) never shifts.
    Box(
        modifier = Modifier
            .size(buttonSize)
            .graphicsLayer {
                val scale = 1f - 0.12f * pressAnim
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (glassCircle) {
                    Modifier
                        .clip(CircleShape)
                        .background(
                            // (v2.1.42 Smoked Black) black 48% smoked
                            // glass, always — no white fill on tap.
                            Brush.linearGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.48f),
                                    Color.Black.copy(alpha = 0.42f),
                                ),
                            ),
                            CircleShape,
                        )
                        .border(
                            1.dp,
                            Color.White.copy(alpha = 0.24f),
                            CircleShape,
                        )
                } else {
                    // (v2.1.42 Smoked Black) Toolbar buttons: black
                    // 48% smoked glass circle, white 24% border.
                    Modifier
                        .clip(CircleShape)
                        .background(ZaynPlayerTokens.glassBrush(), CircleShape)
                        .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                },
            )
            .clickable(interactionSource = interactionSource, indication = null, role = Role.Button, onClick = onClick),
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
                icon = PlayerIcons.next, id = "next",
            )
        },
        PlayerControlAction(
            PlayerStrings.SUBTITLES, onSubtitleClick,
            icon = PlayerIcons.subtitles, id = "subtitles",
        ),
        PlayerControlAction(
            PlayerStrings.AUDIO, onAudioClick,
            icon = PlayerIcons.audio, id = "audio",
        ),
        // (v2.1.29 quality) Always visible, right after Audio — the
        // owner could not find any resolution option before (the old
        // video-settings action was hard-wired null at both call
        // sites). Lists Auto + the stream's real renditions.
        PlayerControlAction(
            PlayerStrings.INFO_QUALITY, onQualityClick,
            icon = PlayerIcons.quality, id = "quality",
        ),
        onChaptersClick?.let {
            PlayerControlAction(
                PlayerStrings.CHAPTERS, it,
                icon = PlayerIcons.episodes, id = "chapters",
            )
        },
        // (2026-12-16 owner order) No separate Servers button:
        // servers live inside the Quality panel (left column).
        onEpisodesClick?.let {
            PlayerControlAction(
                PlayerStrings.EPISODES, it,
                icon = PlayerIcons.episodes, id = "episodes",
            )
        },
        PlayerControlAction(
            "${PlayerStrings.SPEED} ${formatPlaybackSpeedLabel(playbackSnapshot.playbackSpeed)}",
            onSpeedClick, icon = PlayerIcons.speed, id = "speed",
        ),
        // (v2.1.42 owner order) Resize never opens a popup: each tap
        // cycles Fit -> Fill -> Zoom -> Stretch (preview order), and the icon
        // itself changes to show the current mode.
        PlayerControlAction(
            resizeMode.label, onResizeModeClick,
            icon = when (resizeMode) {
                PlayerResizeMode.Fit -> PlayerIcons.resizeFit
                PlayerResizeMode.Fill -> PlayerIcons.resizeFill
                PlayerResizeMode.Zoom -> PlayerIcons.resizeZoom
                PlayerResizeMode.Stretch -> PlayerIcons.resizeStretch
            },
            id = "resize",
        ),
        // (2026-12-16 owner order) External + Info back in the
        // bottom options row, like before.
        onOpenInExternalPlayer?.let {
            PlayerControlAction(
                PlayerStrings.OPEN_EXTERNAL_PLAYER, it,
                icon = PlayerIcons.external, id = "external",
            )
        },
        onStreamInfoClick?.let {
            PlayerControlAction(
                PlayerStrings.STREAM_INFO, it,
                icon = PlayerIcons.info, id = "info",
            )
        },
        onSubmitIntroClick?.let {
            PlayerControlAction(
                PlayerStrings.SUBMIT_INTRO, it,
                icon = Icons.Outlined.Flag, id = "submitIntro",
            )
        },
    )

internal data class PlayerControlAction(
    val description: String,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val painter: Painter? = null,
    val iconSize: Dp = 24.dp,
    // Stable identity for preview-#4 active/pop state (descriptions
    // change with speed/resize values, so they cannot key it).
    val id: String = "",
)
