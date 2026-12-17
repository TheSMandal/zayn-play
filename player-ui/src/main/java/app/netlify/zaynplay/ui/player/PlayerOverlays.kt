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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (Phase 5B native Player) Overlays, ported from Nuvio's PlayerOverlays.kt:
 * GestureFeedbackPill, PauseMetadataOverlay, ErrorModal. Adaptation:
 * PauseMetadataOverlay's logo used Coil AsyncImage — :player-ui fetches
 * no images, so the title text is always shown (same layout, same sizes).
 * ParentalGuideOverlay is NOT ported: Zayn has no parental-guide feed.
 */
@Composable
internal fun GestureFeedbackPill(
    feedback: GestureFeedbackState,
    modifier: Modifier = Modifier,
) {
    // (gradient look) Charcoal gradient pill; danger reads lighter.
    val backgroundBrush = ZaynPlayerTokens.panelBrush(
        alpha = if (feedback.isDanger) 0.96f else 0.88f,
    )
    // (v2.1.52) Feedback icon tile colour matches its action.
    val iconTileColors = when (feedback.icon) {
        GestureFeedbackIcon.Speed -> ZaynTiles.playback
        GestureFeedbackIcon.Brightness -> ZaynTiles.media
        GestureFeedbackIcon.Volume, GestureFeedbackIcon.VolumeMuted -> ZaynTiles.language
        GestureFeedbackIcon.SeekForward, GestureFeedbackIcon.SeekBackward -> ZaynTiles.general
    }
    val icon = when (feedback.icon) {
        GestureFeedbackIcon.Speed -> PlayerIcons.speed
        GestureFeedbackIcon.Brightness -> PlayerIcons.sun
        GestureFeedbackIcon.Volume -> PlayerIcons.volume
        GestureFeedbackIcon.VolumeMuted -> PlayerIcons.volumeMuted
        GestureFeedbackIcon.SeekForward -> PlayerIcons.fwd10
        GestureFeedbackIcon.SeekBackward -> PlayerIcons.rew10
    }
    val iconTint = Color.White
    val messageText = feedback.message.orEmpty()
    val secondaryMessageText = feedback.secondaryMessage

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(backgroundBrush)
            .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(24.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(9.dp))
                .playerTile(iconTileColors, RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = messageText,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
        )
        secondaryMessageText?.let { secondaryMessage ->
            Text(
                text = secondaryMessage,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = feedback.secondaryMessageColor ?: Color.White.copy(alpha = 0.92f),
            )
        }
    }
}

@Composable
internal fun PauseMetadataOverlay(
    title: String,
    logo: String?,
    isEpisode: Boolean,
    seasonNumber: Int?,
    episodeNumber: Int?,
    episodeTitle: String?,
    pauseDescription: String?,
    providerName: String,
    metrics: PlayerLayoutMetrics,
    horizontalSafePadding: Dp,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.85f),
                        Color.Black.copy(alpha = 0.45f),
                        Color.Transparent,
                    ),
                ),
            ),
    ) {
        val compactHeight = maxHeight < 420.dp
        val veryCompactHeight = maxHeight < 340.dp
        val topPadding = if (compactHeight) 24.dp else 40.dp
        val bottomPadding = when {
            veryCompactHeight -> 24.dp
            compactHeight -> 40.dp
            else -> 120.dp
        }
        val titleFontScale = if (compactHeight) 1.35f else 1.8f
        val descriptionStyle = if (compactHeight) {
            MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp)
        } else {
            MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp)
        }
        val descriptionMaxLines = if (compactHeight) 2 else 3
        val descriptionWidthFraction = if (compactHeight) 0.82f else 0.62f

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = horizontalSafePadding + metrics.horizontalPadding,
                    end = horizontalSafePadding + metrics.horizontalPadding,
                    top = topPadding,
                    bottom = bottomPadding,
                ),
            verticalArrangement = Arrangement.Bottom,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ZaynIconTile(ZaynGlyph.FILM, ZaynTiles.playback, size = 28.dp)
                Spacer(modifier = Modifier.size(10.dp))
                Text(
                    text = PlayerStrings.YOURE_WATCHING,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color(0xFFA3A3A3),
                )
            }
            Spacer(modifier = Modifier.height(if (compactHeight) 8.dp else 12.dp))

            Text(
                text = title,
                style = MaterialTheme.typography.displayMedium.copy(
                    fontSize = max(metrics.titleSize.value * titleFontScale, 32f).sp,
                    fontWeight = FontWeight.ExtraBold,
                ),
                color = Color.White,
                maxLines = if (compactHeight) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )

            val episodeInfo = if (isEpisode && seasonNumber != null && episodeNumber != null) {
                PlayerStrings.episodeCodeFull(seasonNumber, episodeNumber)
            } else {
                providerName
            }

            Text(
                text = episodeInfo,
                style = MaterialTheme.typography.bodyLarge,
                // (v2.1.25 full-app audit) Smoky desc #d6d6e2; was #CCCCCC.
                color = Color(0xFFD4D4D4),
                modifier = Modifier.padding(top = if (compactHeight) 6.dp else 8.dp),
            )

            if (!episodeTitle.isNullOrBlank()) {
                Text(
                    text = localizedEpisodeTitle(episodeTitle, episodeNumber) ?: episodeTitle,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    maxLines = if (compactHeight) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = if (compactHeight) 8.dp else 12.dp),
                )
            }

            if (!pauseDescription.isNullOrBlank()) {
                Text(
                    text = pauseDescription,
                    style = descriptionStyle,
                    // (v2.1.25 full-app audit) Smoky desc #d6d6e2; was #D6D6D6.
                    color = Color(0xFFD4D4D4),
                    softWrap = true,
                    textAlign = TextAlign.Start,
                    maxLines = descriptionMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = if (compactHeight) 10.dp else 16.dp)
                        .fillMaxWidth(descriptionWidthFraction),
                )
            }
        }
    }
}

@Composable
internal fun ErrorModal(
    message: String,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ZaynPlayerTokens.panelBrush(alpha = 0.94f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ZaynIconTile(ZaynGlyph.INFO, ZaynTiles.playback, size = 48.dp)
            Text(
                text = PlayerStrings.PLAYBACK_ERROR,
                style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                color = Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            // (v2.1.29 seek-error) Retry (re-attempt at the same
            // position) beside Go back. Go back really leaves the
            // player now — it used to only dismiss this overlay,
            // leaving a dead player whose next seek re-showed it.
            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(min = 140.dp, max = 200.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .playerTile(ZaynTiles.update, RoundedCornerShape(16.dp))
                        .clickable(onClick = onRetry),
                ) {
                    Text(
                        text = PlayerStrings.RETRY,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                }
                Box(
                    modifier = Modifier
                        .widthIn(min = 140.dp, max = 200.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .playerTile(ZaynTiles.about, RoundedCornerShape(16.dp))
                        .clickable(onClick = onDismiss),
                ) {
                    Text(
                        text = PlayerStrings.GO_BACK,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
