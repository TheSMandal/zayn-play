package app.netlify.zaynplay.ui.player

import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynTiles

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.math.abs

/**
 * (v2.1.43 owner pick, preview Design 3) Speed opens the same popup
 * as every other option — the preview's exact option list — instead
 * of silently cycling. Selecting applies the real rate and closes
 * after the preview's 260ms, with the check on the current speed.
 */
@Composable
internal fun PlayerSpeedPanel(
    currentSpeed: Float,
    onSelect: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = listOf(
        0.5f to "0.5x",
        0.75f to "0.75x",
        1f to "1x Normal",
        1.25f to "1.25x",
        1.5f to "1.5x",
        2f to "2x",
    )
    PlayerSidePanel(
        onDismiss = onDismiss,
        headerGlyph = ZaynGlyph.CLOCK, headerColors = ZaynTiles.playback,
        header = { PanelHeaderText(PlayerStrings.SPEED) },
    ) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(options, key = { it.first }) { (speed, label) ->
                PlayerPanelRow(
                    title = label,
                    selected = abs(speed - currentSpeed) < 0.01f,
                    glyph = ZaynGlyph.CLOCK, tileColors = ZaynTiles.playback,
                    onClick = { onSelect(speed) },
                )
            }
        }
    }
}
