package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * (Phase 5B native Player) Episodes panel, ported from Nuvio's
 * PlayerEpisodesPanel.kt. Until the episode-list feed exists, the panel
 * is never opened (the Episodes action only appears when the list is
 * non-empty — see ZaynPlayerScreen.kt), so this is the row layout for
 * when the feed lands.
 */
@Composable
internal fun PlayerEpisodesPanel(
    episodes: List<PlayerEpisode>,
    currentEpisodeNumber: Int?,
    onSelect: (PlayerEpisode) -> Unit,
    onDismiss: () -> Unit,
) {
    PlayerSidePanel(
        onDismiss = onDismiss,
        header = { PanelHeaderText(PlayerStrings.EPISODES) },
    ) {
        if (episodes.isEmpty()) {
            Text(
                text = PlayerStrings.NO_EPISODES_AVAILABLE,
                color = Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
            )
            return@PlayerSidePanel
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            itemsIndexed(episodes, key = { _, episode -> episode.id }) { _, episode ->
                val isCurrent = currentEpisodeNumber != null && episode.episode == currentEpisodeNumber
                Column {
                    PlayerPanelRow(
                        title = PlayerStrings.episodeTitleFormat(
                            episode.season ?: 0,
                            episode.episode ?: 0,
                            episode.title,
                        ),
                        subtitle = episode.released,
                        selected = isCurrent,
                        onClick = { onSelect(episode) },
                    )
                    PlayerPanelDivider()
                }
            }
        }
    }
}
