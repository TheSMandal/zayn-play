package app.netlify.zaynplay.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import app.netlify.zaynplay.ui.home.ZaynTiles
import kotlin.math.roundToInt

/**
 * (Phase 5B native Player) Foldable (hinge) controls, ported from Nuvio's
 * FoldControls.kt. Zayn has no fold detection, so the fold layout is
 * unreachable today (foldLayout is always false from the Zayn screen) —
 * the file is ported for completeness, not wired to a live fold state.
 * Adaptations: Party / engine-switch / video-settings / submit-intro
 * tiles are gone (same reasons as PlayerControls.kt); badges are Zayn
 * PlayerBadge chips; NuvioTokens values are local constants.
 */
private val TileShape = RoundedCornerShape(22.dp) // (v2.1.52) grouped-tile radius
private val TileBorder = Color.White.copy(alpha = 0.24f) // (v2.1.42 Smoked Black)
private val TileGap = 10.dp
private val RowHeight = 60.dp
private val SideTileWidth = 56.dp
private const val DimmedAlpha = 0.02f

@Composable
internal fun FoldControls(
    title: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    episodeTitle: String?,
    playbackSnapshot: PlayerPlaybackSnapshot,
    displayedPositionMs: Long,
    badges: List<PlayerBadge>,
    resizeMode: PlayerResizeMode,
    showRemainingTime: Boolean,
    onRuntimeClick: () -> Unit,
    onInteraction: () -> Unit,
    onBack: () -> Unit,
    onLockToggle: () -> Unit,
    onNextEpisodeClick: (() -> Unit)?,
    onTogglePlayback: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onScrubChange: (Long) -> Unit,
    onScrubFinished: (Long) -> Unit,
    onSubtitleClick: () -> Unit,
    onAudioClick: () -> Unit,
    onQualityClick: () -> Unit,
    onSourcesClick: (() -> Unit)?,
    onEpisodesClick: (() -> Unit)?,
    onChaptersClick: (() -> Unit)?,
    chapters: List<PlayerChapter>,
    onSpeedClick: () -> Unit,
    onResizeModeClick: () -> Unit,
    onOpenInExternalPlayer: (() -> Unit)?,
    onStreamInfoClick: (() -> Unit)?,
    gestureController: PlayerGestureController?,
    activeActionId: String? = null,
    dimmed: Boolean,
    onWake: () -> Unit,
    horizontalSafePadding: Dp,
    modifier: Modifier = Modifier,
) {
    val currentOnWake by rememberUpdatedState(onWake)
    val contentAlpha by animateFloatAsState(
        targetValue = if (dimmed) DimmedAlpha else 1f,
        animationSpec = tween(durationMillis = if (dimmed) 700 else 120),
        label = "foldControlsAlpha",
    )
    val actions = playerControlActions(
        playbackSnapshot = playbackSnapshot,
        resizeMode = resizeMode,
        onSubtitleClick = onSubtitleClick,
        onAudioClick = onAudioClick,
        onQualityClick = onQualityClick,
        onSourcesClick = onSourcesClick,
        onEpisodesClick = onEpisodesClick,
        onChaptersClick = onChaptersClick,
        onNextEpisodeClick = null,
        onSpeedClick = onSpeedClick,
        onResizeModeClick = onResizeModeClick,
        onOpenInExternalPlayer = onOpenInExternalPlayer,
        onStreamInfoClick = onStreamInfoClick,
        onSubmitIntroClick = null,
    )
    val interact: (() -> Unit) -> () -> Unit = { action ->
        {
            onInteraction()
            action()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(dimmed) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    currentOnWake()
                    if (dimmed) {
                        down.consume()
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    }
                }
            }
            .graphicsLayer { alpha = contentAlpha }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .padding(horizontal = 16.dp + horizontalSafePadding, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(TileGap, Alignment.CenterVertically),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(RowHeight),
            horizontalArrangement = Arrangement.spacedBy(TileGap),
        ) {
            IconTile(
                icon = PlayerIcons.back,
                description = PlayerStrings.CLOSE_PLAYER,
                onClick = onBack,
                tileColors = ZaynTiles.about,
            )
            NowPlayingTile(
                title = title,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                episodeTitle = episodeTitle,
                onNextEpisodeClick = onNextEpisodeClick?.let(interact),
                modifier = Modifier.weight(1f),
            )
            IconTile(
                icon = PlayerIcons.lock,
                description = PlayerStrings.LOCK_CONTROLS,
                onClick = onLockToggle,
                tileColors = ZaynTiles.general,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 72.dp, max = 132.dp),
            horizontalArrangement = Arrangement.spacedBy(TileGap),
        ) {
            if (gestureController != null) {
                LevelTile(
                    icon = { PlayerIcons.sun },
                    tileColors = ZaynTiles.media,
                    description = PlayerStrings.BRIGHTNESS,
                    read = gestureController::currentBrightness,
                    write = gestureController::setBrightness,
                    modifier = Modifier.width(SideTileWidth),
                )
            }
            Tile(onClick = interact(onSeekBack), modifier = Modifier.weight(1f).fillMaxHeight(), background = playerTileBrush(ZaynTiles.general)) {
                Icon(
                    imageVector = PlayerIcons.rew10,
                    contentDescription = PlayerStrings.SEEK_BACK_10,
                    tint = Color.White,
                    modifier = Modifier.size(PlayerIconXl),
                )
            }
            Tile(
                onClick = interact(onTogglePlayback),
                modifier = Modifier.weight(1.4f).fillMaxHeight(),
                // (v2.1.52) Play/pause = Settings playback tile.
                background = playerTileBrush(ZaynTiles.playback),
            ) {
                if (playbackSnapshot.isLoading) {
                    PlayerLoadingIndicator(modifier = Modifier.size(PlayerIconXxl))
                } else {
                    Icon(
                        imageVector = if (playbackSnapshot.isPlaying) PlayerIcons.pause else PlayerIcons.play,
                        contentDescription = if (playbackSnapshot.isPlaying) PlayerStrings.PAUSE else PlayerStrings.PLAY,
                        tint = Color.White,
                        modifier = Modifier.size(PlayerIconXxl),
                    )
                }
            }
            Tile(onClick = interact(onSeekForward), modifier = Modifier.weight(1f).fillMaxHeight(), background = playerTileBrush(ZaynTiles.general)) {
                Icon(
                    imageVector = PlayerIcons.fwd10,
                    contentDescription = PlayerStrings.SEEK_FORWARD_10,
                    tint = Color.White,
                    modifier = Modifier.size(PlayerIconXl),
                )
            }
            if (gestureController != null) {
                LevelTile(
                    icon = { level -> if (level <= 0.001f) PlayerIcons.volumeMuted else PlayerIcons.volume },
                    tileColors = ZaynTiles.language,
                    description = PlayerStrings.VOLUME,
                    read = { gestureController.currentVolume()?.fraction },
                    write = { gestureController.setVolume(it)?.fraction },
                    modifier = Modifier.width(SideTileWidth),
                )
            }
        }

        Tile(onClick = null, modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight)) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (badges.isNotEmpty()) {
                    PlayerBadges(badges = badges, modifier = Modifier.padding(bottom = 10.dp))
                }
                PlayerChapterTitle(chapters = chapters, positionMs = displayedPositionMs)
                TimelineRow(
                    chapters = chapters,
                    playbackSnapshot = playbackSnapshot,
                    displayedPositionMs = displayedPositionMs,
                    showRemainingTime = showRemainingTime,
                    onScrubChange = onScrubChange,
                    onScrubFinished = {
                        onInteraction()
                        onScrubFinished(it)
                    },
                    onRuntimeClick = interact(onRuntimeClick),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(TileGap),
        ) {
            actions.forEach { action ->
                ActionTile(action = action, active = action.id == activeActionId, onClick = interact(action.onClick))
            }
        }
    }
}

@Composable
private fun Tile(
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    background: Brush = ZaynPlayerTokens.glassBrush(),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .clip(TileShape)
            .background(background)
            .border(PlayerBorderThin, TileBorder, TileShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
private fun IconTile(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    tint: Color = Color.White,
    tileColors: Pair<Color, Color> = ZaynTiles.general,
) {
    Tile(
        onClick = onClick, modifier = Modifier.size(RowHeight),
        background = playerTileBrush(tileColors),
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(PlayerIconLg))
    }
}

@Composable
private fun NowPlayingTile(
    title: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    episodeTitle: String?,
    onNextEpisodeClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Tile(onClick = null, modifier = modifier.fillMaxHeight()) {
        Row(
            modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (seasonNumber != null && episodeNumber != null) {
                    val episodeCode = PlayerStrings.episodeCodeFull(seasonNumber, episodeNumber)
                    val displayEpisodeTitle = localizedEpisodeTitle(episodeTitle, episodeNumber)
                    Text(
                        text = if (displayEpisodeTitle.isNullOrBlank()) episodeCode else "$episodeCode • $displayEpisodeTitle",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.64f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onNextEpisodeClick != null) {
                Box(
                    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(15.dp))
                        .playerTile(ZaynTiles.playback, RoundedCornerShape(15.dp))
                        .clickable(onClick = onNextEpisodeClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = PlayerIcons.next,
                        contentDescription = PlayerStrings.NEXT_EPISODE,
                        tint = Color.White,
                        modifier = Modifier.size(PlayerIconLg),
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionTile(action: PlayerControlAction, active: Boolean = false, onClick: () -> Unit) {
    // (v2.1.43 owner order) Always smoked glass, even while its popup
    // is open — a tapped player button never turns white. `active`
    // is kept for call-site compatibility and no longer recolours.
    Tile(onClick = onClick, modifier = Modifier.width(92.dp).height(76.dp), background = ZaynPlayerTokens.glassBrush()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // (v2.1.52) Action icon sits on its Settings tile.
            Box(
                modifier = Modifier.size(32.dp)
                    .playerTile(playerActionTileColors(action.id), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (action.painter != null) {
                    Icon(action.painter, null, tint = Color.White, modifier = Modifier.size(PlayerIconMd))
                } else if (action.icon != null) {
                    Icon(action.icon, null, tint = Color.White, modifier = Modifier.size(PlayerIconMd))
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = action.description,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 13.sp),
                color = Color.White.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }
}

@Composable
private fun TimeLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = Color.White.copy(alpha = 0.85f),
        maxLines = 1,
        modifier = modifier,
    )
}

@Composable
internal fun FoldLockedControls(
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = PlayerStrings.UNLOCK_CONTROLS
    Box(
        modifier = modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Tile(onClick = onUnlock, modifier = Modifier.height(RowHeight), background = playerTileBrush(ZaynTiles.update)) {
            Row(
                modifier = Modifier.padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(PlayerIcons.unlock, null, tint = Color.White, modifier = Modifier.size(PlayerIconLg))
                Spacer(Modifier.width(12.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun TimelineRow(
    chapters: List<PlayerChapter>,
    playbackSnapshot: PlayerPlaybackSnapshot,
    displayedPositionMs: Long,
    showRemainingTime: Boolean,
    onScrubChange: (Long) -> Unit,
    onScrubFinished: (Long) -> Unit,
    onRuntimeClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TimeLabel(formatPlaybackTime(displayedPositionMs))
        PlayerTimeline(
            chapters = chapters,
            snapshot = playbackSnapshot,
            displayedPositionMs = displayedPositionMs,
            onScrubChange = onScrubChange,
            onScrubFinished = onScrubFinished,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        )
        TimeLabel(
            text = if (showRemainingTime) {
                formatPlaybackRuntime(displayedPositionMs, playbackSnapshot.durationMs, true)
            } else {
                formatPlaybackTime(playbackSnapshot.durationMs)
            },
            modifier = Modifier.clickable(onClick = onRuntimeClick),
        )
    }
}

@Composable
private fun LevelTile(
    icon: (Float) -> ImageVector,
    tileColors: Pair<Color, Color>,
    description: String,
    read: () -> Float?,
    write: (Float) -> Float?,
    modifier: Modifier = Modifier,
) {
    var level by remember { mutableStateOf(read()) }
    var adjusting by remember { mutableStateOf(false) }
    LaunchedEffect(adjusting) {
        while (!adjusting) {
            delay(1000)
            level = read()
        }
    }
    val fraction = level?.coerceIn(0f, 1f) ?: 0f
    val update: (Float) -> Unit = { level = write(it.coerceIn(0f, 1f)) ?: level }
    val currentUpdate by rememberUpdatedState(update)
    val accent = playerTileBrush(tileColors)
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(TileShape)
            .background(ZaynPlayerTokens.glassBrush())
            .border(PlayerBorderThin, TileBorder, TileShape)
            .drawBehind {
                clipRect(top = size.height * (1f - fraction)) {
                    drawRect(brush = accent, alpha = 0.5f)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset -> currentUpdate(1f - offset.y / size.height) }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { adjusting = true },
                    onDragEnd = { adjusting = false },
                    onDragCancel = { adjusting = false },
                ) { change, _ ->
                    change.consume()
                    currentUpdate(1f - change.position.y / size.height)
                }
            }
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            },
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TimeLabel("${(fraction * 100).roundToInt()}")
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier.size(32.dp)
                    .playerTile(tileColors, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon(fraction), null, tint = Color.White, modifier = Modifier.size(PlayerIconMd))
            }
        }
    }
}
