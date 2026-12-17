package app.netlify.zaynplay.ui.player

import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynTiles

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
 * PlayerEpisodesPanel.kt. (v2.1.29) Fed by MainActivity from the
 * details episode list; the Episodes action only appears when the
 * list is non-empty (see ZaynPlayerScreen.kt). The current row is
 * matched by id (list index), never by episode number — S1E1 and
 * S2E1, or sub/dub rows, share numbers.
 */
@Composable
internal fun PlayerEpisodesPanel(
    episodes: List<PlayerEpisode>,
    currentEpisodeId: String?,
    onSelect: (PlayerEpisode) -> Unit,
    onDismiss: () -> Unit,
) {
    PlayerSidePanel(
        onDismiss = onDismiss,
        headerGlyph = ZaynGlyph.FILM, headerColors = ZaynTiles.providers,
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
                val isCurrent = currentEpisodeId != null && episode.id == currentEpisodeId
                Column {
                    PlayerPanelRow(
                        title = PlayerStrings.episodeTitleFormat(
                            episode.season ?: 0,
                            episode.episode ?: 0,
                            episode.title,
                        ),
                        subtitle = episode.released,
                        selected = isCurrent,
                        glyph = ZaynGlyph.FILM, tileColors = ZaynTiles.providers,
                        onClick = { onSelect(episode) },
                    )
                    PlayerPanelDivider()
                }
            }
        }
    }
}
