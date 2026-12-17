package app.netlify.zaynplay.ui.player

import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynTiles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * (Phase 5B native Player) Sources panel, ported from Nuvio's
 * PlayerSourcesPanel.kt. Until a last-play-params feed exists, the
 * sources list is empty and the panel shows its honest empty state
 * (the Sources action never appears while the list is empty — see
 * ZaynPlayerScreen.kt). The row shows the server name + quality chip,
 * matching Nuvio's ServerRow layout.
 */
@Composable
internal fun PlayerSourcesPanel(
    sources: List<ZaynPlayerLink>,
    loading: Boolean,
    error: String?,
    onSelect: (ZaynPlayerLink) -> Unit,
    onDismiss: () -> Unit,
) {
    PlayerSidePanel(
        onDismiss = onDismiss,
        headerGlyph = ZaynGlyph.SERVER, headerColors = ZaynTiles.providers,
        header = { PanelHeaderText(PlayerStrings.SOURCES) },
    ) {
        when {
            loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PlayerLoadingIndicator()
                }
            }
            error != null -> {
                Text(
                    text = error,
                    color = Color.White.copy(alpha = 0.72f),
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            sources.isEmpty() -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(top = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = PlayerStrings.NO_SOURCES,
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = PlayerStrings.NO_SOURCES_DESCRIPTION,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.72f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            else -> {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(sources, key = { it.url }) { link ->
                        PlayerPanelRow(
                            // (v2.1.29 null-fix) Real values only:
                            // blank quality hides the subtitle line
                            // instead of rendering an empty/"null" row.
                            title = link.name.ifBlank { link.source }
                                .ifBlank { link.qualityLabel }
                                .ifBlank { "${PlayerStrings.SOURCES} ${link.index + 1}" },
                            subtitle = link.qualityLabel.takeIf { it.isNotBlank() },
                            selected = false,
                            glyph = ZaynGlyph.SERVER, tileColors = ZaynTiles.providers,
                            onClick = { onSelect(link) },
                        )
                        PlayerPanelDivider()
                    }
                }
            }
        }
    }
}
