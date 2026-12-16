package app.netlify.zaynplay.ui.player

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Toc
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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
            icon = if (isLocked) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
            onClick = onLockToggle,
        )
        PlayerBackButton(
            onClick = onBack,
            containerColor = Color.Black.copy(alpha = 0.55f),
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
    // (v2.1.30 owner pick, preview #4 "Gradient Active Pop") Circular
    // glass buttons, no dock: inactive = white 9% fill + white 12%
    // border; active = red→orange gradient (#ff2d20→#ff7a18) with
    // orange glow; the last-tapped button also pops to 1.14× scale.
    // Persistent on-states available here (speed ≠ 1.0, resize ≠ Fit)
    // wear the gradient while on; sheet-opening actions have no
    // persistent state, so for them the gradient+pop is last-tapped
    // focus feedback. rememberSaveable so the focus survives the
    // controls hiding/showing.
    var lastTappedId by rememberSaveable { mutableStateOf<String?>(null) }
    val onStateIds = buildSet {
        if (playbackSnapshot.playbackSpeed != 1f) add("speed")
        if (resizeMode != PlayerResizeMode.Fit) add("resize")
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().padding(horizontal = PlayerTimelineContentInset),
        ) {
            val timeReserve = 124.dp
            // (v2.1.38 owner) Comfortable gaps between the bottom
            // buttons — 8dp felt cramped; 16dp reads professional.
            // Adaptive buttonSize below still shrinks on narrow
            // widths so the centred row never reaches the time.
            val buttonGap = 16.dp
            val availableForRow = (maxWidth - timeReserve * 2).coerceAtLeast(0.dp)
            val buttonSize = if (actions.isEmpty()) {
                48.dp
            } else {
                ((availableForRow - buttonGap * (actions.size - 1)) / actions.size)
                    .coerceIn(36.dp, 48.dp)
            }
            Row(
                modifier = Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(buttonGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                actions.forEach { action ->
                    PlayerAction(
                        description = action.description,
                        onClick = {
                            lastTappedId = action.id
                            onInteraction()
                            action.onClick()
                        },
                        icon = action.icon,
                        painter = action.painter,
                        iconSize = buttonSize * 0.55f,
                        buttonSize = buttonSize,
                        glassCircle = true,
                        gradientActive = action.id == lastTappedId || action.id in onStateIds,
                        popped = action.id == lastTappedId,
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
    // Preview #4 styling, options row only; toolbar buttons keep the
    // plain look. glassCircle = circular glass button; gradientActive
    // = gradient fill + glow; popped = 1.14× scale (last-tapped).
    glassCircle: Boolean = false,
    gradientActive: Boolean = false,
    popped: Boolean = false,
) {
    // Box + clickable, not IconButton: M3 IconButton enforces a 48dp
    // minimum interactive size in layout, which would defeat the
    // adaptive buttonSize above. Same look (circular ripple, centered
    // icon) at any size.
    val activeAnim by animateFloatAsState(
        targetValue = if (gradientActive) 1f else 0f,
        animationSpec = tween(160, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)),
        label = "playerActionActive",
    )
    val popAnim by animateFloatAsState(
        targetValue = if (popped) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 600f),
        label = "playerActionPop",
    )
    // Pop is a graphicsLayer scale: layout (centering, gaps, time
    // clearance) never shifts; the 8dp gap absorbs the ≤3.4dp visual
    // overflow on each side.
    Box(
        modifier = Modifier
            .size(buttonSize)
            .graphicsLayer {
                val scale = 1f + 0.14f * popAnim
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (glassCircle) {
                    Modifier
                        .shadow(
                            elevation = (10f * activeAnim).dp,
                            shape = CircleShape,
                            ambientColor = Color(0xFFFFFFFF).copy(alpha = 0.55f * activeAnim),
                            spotColor = Color(0xFFFFFFFF).copy(alpha = 0.55f * activeAnim),
                        )
                        .clip(CircleShape)
                        .background(
                            // (v2.1.42 Smoked Black) inactive = black
                            // 48% smoked glass; fades out as the white
                            // active fill fades in.
                            Brush.linearGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.48f * (1f - activeAnim)),
                                    Color.Black.copy(alpha = 0.42f * (1f - activeAnim)),
                                ),
                            ),
                            CircleShape,
                        )
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFFFFFFFF).copy(alpha = activeAnim),
                                    Color(0xFFD9D9D9).copy(alpha = activeAnim),
                                ),
                            ),
                            CircleShape,
                        )
                        .border(
                            1.dp,
                            Color.White.copy(alpha = 0.24f * (1f - activeAnim)),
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
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // (v2.1.30 B&W) Selected button is a white fill — its icon
        // fades white -> black with the same animation.
        val iconTint = if (glassCircle) androidx.compose.ui.graphics.lerp(tint, Color.Black, activeAnim) else tint
        if (painter != null) {
            Icon(painter, description, tint = iconTint, modifier = Modifier.size(iconSize))
        } else if (icon != null) {
            Icon(icon, description, tint = iconTint, modifier = Modifier.size(iconSize))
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
                icon = Icons.Outlined.SkipNext, iconSize = 40.dp, id = "next",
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
            icon = Icons.Outlined.HighQuality, id = "quality",
        ),
        onChaptersClick?.let {
            PlayerControlAction(
                PlayerStrings.CHAPTERS, it,
                icon = Icons.AutoMirrored.Outlined.Toc, id = "chapters",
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
            onSpeedClick, icon = Icons.Outlined.Speed, id = "speed",
        ),
        // (v2.1.42 owner order) Resize never opens a popup: each tap
        // cycles Fit -> Fill -> Zoom exactly as before, and the icon
        // itself changes to show the current mode.
        PlayerControlAction(
            resizeMode.label, onResizeModeClick,
            icon = when (resizeMode) {
                PlayerResizeMode.Fit -> PlayerIcons.aspectRatio
                PlayerResizeMode.Fill -> Icons.Outlined.Crop
                PlayerResizeMode.Zoom -> Icons.Outlined.ZoomIn
            },
            id = "resize",
        ),
        // (2026-12-16 owner order) External + Info back in the
        // bottom options row, like before.
        onOpenInExternalPlayer?.let {
            PlayerControlAction(
                PlayerStrings.OPEN_EXTERNAL_PLAYER, it,
                icon = Icons.AutoMirrored.Outlined.OpenInNew, id = "external",
            )
        },
        onStreamInfoClick?.let {
            PlayerControlAction(
                PlayerStrings.STREAM_INFO, it,
                icon = Icons.Outlined.Info, id = "info",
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
