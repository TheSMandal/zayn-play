package app.netlify.zaynplay.ui.player

import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynTiles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * (Phase 5B native Player) Subtitle modal, ported from Nuvio's
 * SubtitleModal.kt. Adaptations:
 * - The AutoSync section is NOT ported: Zayn has no auto-sync engine
 *   (no ASR/audio-fingerprinting). The style panel (delay + appearance)
 *   is ported separately in SubtitleStylePanel.kt.
 * - OpenSubtitles is NOT ported: Zayn's only subtitle provider is
 *   Addic7ed (subtitlesSearch/subtitlesLoad bridge). The "Addons"
 *   section lists Addic7ed results.
 * - The embedded-track list + Off row + style panel entry are verbatim
 *   in layout; the search language defaults to "en" (see the port
 *   report — the page's subtitle-language preference has no native feed).
 */
@Composable
internal fun SubtitleModal(
    embeddedTracks: List<SubtitleTrack>,
    selectedSubtitleIndex: Int,
    addonSubtitles: List<AddonSubtitle>,
    selectedAddonSubtitleId: String?,
    isLoadingAddonSubtitles: Boolean,
    useCustomSubtitles: Boolean,
    subtitleStyle: SubtitleStyleState,
    subtitleDelayMs: Int,
    onSubtitleStyleChange: (SubtitleStyleState) -> Unit,
    onSubtitleDelayChange: (Int) -> Unit,
    onSelectEmbedded: (Int) -> Unit,
    onSelectOff: () -> Unit,
    onSelectAddon: (AddonSubtitle) -> Unit,
    onFetchAddons: () -> Unit,
    onDismiss: () -> Unit,
) {
    var showStylePanel by remember { mutableStateOf(false) }
    PlayerSidePanel(
        onDismiss = onDismiss,
        headerGlyph = ZaynGlyph.LIST, headerColors = ZaynTiles.language,
        header = { PanelHeaderText(PlayerStrings.SUBTITLES) },
    ) {
        if (showStylePanel) {
            SubtitleStylePanel(
                style = subtitleStyle,
                delayMs = subtitleDelayMs,
                onStyleChange = onSubtitleStyleChange,
                onDelayChange = onSubtitleDelayChange,
                onBack = { showStylePanel = false },
            )
            return@PlayerSidePanel
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                PlayerPanelRow(
                    title = PlayerStrings.OFF,
                    selected = selectedSubtitleIndex < 0 && !useCustomSubtitles,
                    glyph = ZaynGlyph.X, tileColors = ZaynTiles.about,
                    onClick = onSelectOff,
                )
                PlayerPanelDivider()
            }
            items(embeddedTracks, key = { it.id }) { track ->
                PlayerPanelRow(
                    title = track.label,
                    subtitle = PlayerStrings.SUBTITLE_SOURCE_EMBEDDED,
                    selected = track.index == selectedSubtitleIndex && !useCustomSubtitles,
                    glyph = ZaynGlyph.GLOBE, tileColors = ZaynTiles.language,
                    onClick = { onSelectEmbedded(track.index) },
                )
                PlayerPanelDivider()
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = PlayerStrings.ADDONS,
                        style = androidx.compose.material3.MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = Color.White,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = PlayerStrings.SUBTITLE_STYLE,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = ZaynTiles.language.first,
                        modifier = Modifier.clickableIncludingFlingStop { showStylePanel = true },
                    )
                }
            }
            if (isLoadingAddonSubtitles) {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        PlayerLoadingIndicator()
                    }
                }
            } else if (addonSubtitles.isEmpty()) {
                item {
                    PlayerPanelRow(
                        title = PlayerStrings.SEARCH_SUBTITLES,
                        subtitle = PlayerStrings.SUBTITLE_SOURCE_ADDON,
                        glyph = ZaynGlyph.SEARCH, tileColors = ZaynTiles.language,
                        onClick = onFetchAddons,
                    )
                }
            } else {
                items(addonSubtitles, key = { it.id.ifBlank { it.url } }) { addon ->
                    PlayerPanelRow(
                        title = addon.display,
                        subtitle = "${languageLabelForCode(addon.language)} • ${PlayerStrings.SUBTITLE_SOURCE_ADDON}",
                        selected = useCustomSubtitles && selectedAddonSubtitleId == addon.url,
                        glyph = ZaynGlyph.GLOBE, tileColors = ZaynTiles.forName(addon.display),
                        onClick = { onSelectAddon(addon) },
                    )
                    PlayerPanelDivider()
                }
            }
        }
    }
}
