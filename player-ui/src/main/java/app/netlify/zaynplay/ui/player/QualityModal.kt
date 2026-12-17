package app.netlify.zaynplay.ui.player

import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynTiles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * (2026-12-16 owner order) Quality + Server in ONE panel: left side
 * the server list, right side that server's resolutions (Auto plus
 * every real rendition, highest first — never hidden, never
 * invented). Tapping a server switches to it and the right side
 * then shows the new stream's real renditions once they arrive
 * (loading state meanwhile, never the old server's list passed off
 * as the new one's). With no server list the resolutions take the
 * full width, exactly as before.
 */
@Composable
internal fun QualityModal(
    tracks: List<VideoTrack>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    sources: List<ZaynPlayerLink> = emptyList(),
    sourcesLoading: Boolean = false,
    selectedServerUrl: String? = null,
    serverSwitching: Boolean = false,
    onSelectServer: (ZaynPlayerLink) -> Unit = {},
) {
    PlayerSidePanel(
        onDismiss = onDismiss,
        wide = sources.isNotEmpty() || sourcesLoading,
        headerGlyph = ZaynGlyph.EYE, headerColors = ZaynTiles.media,
        header = { PanelHeaderText(PlayerStrings.INFO_QUALITY) },
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (sources.isNotEmpty() || sourcesLoading) {
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Text(
                        text = PlayerStrings.SOURCES,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        color = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 4.dp),
                    )
                    if (sourcesLoading && sources.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            PlayerLoadingIndicator()
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(sources, key = { it.url }) { link ->
                                PlayerPanelRow(
                                    title = link.name.ifBlank { link.source }
                                        .ifBlank { link.qualityLabel }
                                        .ifBlank { "${PlayerStrings.SOURCES} ${link.index + 1}" },
                                    subtitle = link.qualityLabel.takeIf { it.isNotBlank() },
                                    selected = link.url == selectedServerUrl,
                                    glyph = ZaynGlyph.SERVER, tileColors = ZaynTiles.providers,
                                    onClick = { onSelectServer(link) },
                                )
                                PlayerPanelDivider()
                            }
                        }
                    }
                }
                VerticalDivider(
                    color = Color.White.copy(alpha = 0.08f),
                    modifier = Modifier.fillMaxHeight().width(1.dp),
                )
            }
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                if (sources.isNotEmpty() || sourcesLoading) {
                    Text(
                        text = PlayerStrings.INFO_QUALITY,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        color = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 4.dp),
                    )
                }
                if (serverSwitching) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        PlayerLoadingIndicator()
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item {
                            PlayerPanelRow(
                                title = PlayerStrings.AUTO,
                                subtitle = tracks.firstOrNull { it.isSelected }?.label,
                                selected = selectedIndex < 0,
                                glyph = ZaynGlyph.SLIDERS, tileColors = ZaynTiles.media,
                                onClick = { onSelect(-1) },
                            )
                            PlayerPanelDivider()
                        }
                        items(tracks, key = { it.id }) { track ->
                            PlayerPanelRow(
                                title = track.label,
                                subtitle = track.detail,
                                selected = track.index == selectedIndex,
                                glyph = ZaynGlyph.EYE, tileColors = ZaynTiles.media,
                                onClick = { onSelect(track.index) },
                            )
                            PlayerPanelDivider()
                        }
                    }
                }
            }
        }
    }
}
