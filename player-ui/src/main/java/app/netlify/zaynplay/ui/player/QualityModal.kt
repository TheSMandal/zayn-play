package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * (v2.1.29 quality) Resolution panel: Auto (adaptive) plus every real
 * rendition the stream carries, highest first. Shown even when the
 * stream has a single quality — that one real resolution is listed
 * and selectable, never hidden and never invented (owner order
 * 2026-12-16: the resolution option must be visible and work).
 */
@Composable
internal fun QualityModal(
    tracks: List<VideoTrack>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    PlayerSidePanel(
        onDismiss = onDismiss,
        header = { PanelHeaderText(PlayerStrings.INFO_QUALITY) },
    ) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                PlayerPanelRow(
                    title = PlayerStrings.AUTO,
                    subtitle = tracks.firstOrNull { it.isSelected }?.label,
                    selected = selectedIndex < 0,
                    onClick = { onSelect(-1) },
                )
                PlayerPanelDivider()
            }
            items(tracks, key = { it.id }) { track ->
                PlayerPanelRow(
                    title = track.label,
                    subtitle = track.detail,
                    selected = track.index == selectedIndex,
                    onClick = { onSelect(track.index) },
                )
                PlayerPanelDivider()
            }
        }
    }
}
