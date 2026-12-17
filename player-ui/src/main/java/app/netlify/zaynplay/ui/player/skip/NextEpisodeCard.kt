package app.netlify.zaynplay.ui.player.skip

import app.netlify.zaynplay.ui.player.Icons
import app.netlify.zaynplay.ui.player.PlayerIcons

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.netlify.zaynplay.ui.player.NextEpisodeInfo
import app.netlify.zaynplay.ui.player.PlayerStrings
import app.netlify.zaynplay.ui.player.ZaynPlayerTokens
import app.netlify.zaynplay.ui.player.localizedEpisodeTitle
import app.netlify.zaynplay.ui.player.panelBrush
import app.netlify.zaynplay.ui.player.playerTile
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (Phase 5B native Player) Next-episode card, ported from Nuvio's
 * skip/NextEpisodeCard.kt. The thumbnail used Coil AsyncImage in Nuvio;
 * :player-ui fetches no images, so the card shows the episode code +
 * title only (same layout, same sizes). (v2.1.29) The card appears
 * in the last 30 s when the runtime has next-episode info (fed by
 * MainActivity from the details episode list); manual tap only —
 * the countdown params stay null/false, no autoplay.
 */
@Composable
internal fun NextEpisodeCard(
    nextEpisode: NextEpisodeInfo?,
    visible: Boolean,
    isAutoPlaySearching: Boolean,
    autoPlaySourceName: String?,
    autoPlayCountdownSec: Int?,
    blurred: Boolean,
    onPlayNext: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))),
        exit = fadeOut(tween(150, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .width(300.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(ZaynPlayerTokens.panelBrush(alpha = 0.92f))
                .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(26.dp))
                .clickable(enabled = nextEpisode != null, onClick = onPlayNext)
                .padding(12.dp),
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = when {
                            autoPlayCountdownSec != null && autoPlaySourceName != null ->
                                PlayerStrings.nextEpisodePlayingViaCountdown(autoPlaySourceName, autoPlayCountdownSec)
                            isAutoPlaySearching ->
                                PlayerStrings.NEXT_EPISODE_SEARCHING
                            else -> PlayerStrings.NEXT_EPISODE_UP_NEXT
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = PlayerIcons.close,
                        contentDescription = PlayerStrings.DISMISS,
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(18.dp).clickable(onClick = onDismiss),
                    )
                }
                if (nextEpisode != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = PlayerStrings.episodeCodeFull(nextEpisode.season, nextEpisode.episode),
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = ZaynPlayerTokens.accent,
                            )
                            Text(
                                text = localizedEpisodeTitle(nextEpisode.title, nextEpisode.episode)
                                    ?: nextEpisode.title,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            nextEpisode.released?.let { released ->
                                Text(
                                    text = released,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.7f),
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .playerTile(ZaynTiles.playback, RoundedCornerShape(13.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = PlayerIcons.play,
                                contentDescription = PlayerStrings.PLAY_NEXT_EPISODE,
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
