package app.netlify.zaynplay.ui.player

import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynTiles

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * (Phase 5B native Player) Audio track modal, simplified from Nuvio's
 * AudioTrackModal.kt: the track list only. Nuvio's modal also has delay /
 * amplification / centre-mix / night-mode sliders bound to libmpv/Exo
 * audio processors — Zayn's engine does not expose those, so they are
 * NOT ported (no dead sliders).
 */
@Composable
internal fun AudioTrackModal(
    tracks: List<AudioTrack>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    PlayerSidePanel(
        onDismiss = onDismiss,
        headerGlyph = ZaynGlyph.GLOBE, headerColors = ZaynTiles.language,
        header = { PanelHeaderText(PlayerStrings.AUDIO) },
    ) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(tracks, key = { it.id }) { track ->
                PlayerPanelRow(
                    title = track.label,
                    subtitle = track.detail,
                    selected = track.index == selectedIndex,
                    glyph = ZaynGlyph.GLOBE, tileColors = ZaynTiles.language,
                    onClick = { onSelect(track.index) },
                )
                PlayerPanelDivider()
            }
        }
    }
}
