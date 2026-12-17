package app.netlify.zaynplay.ui.player

import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynTiles

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * (Phase 5B native Player) Stream info, ported from Nuvio's
 * StreamInfoOverlay.kt. Only the rows Zayn can fill are shown:
 * resolution (videoW × videoH), quality label, source, audio language.
 * Codec / fps / bitrate / audio rows are NOT rendered — Zayn's engine
 * never reports them, and the player must not invent them.
 */
@Composable
internal fun StreamInfoOverlay(
    mediaInfo: PlayerMediaInfo,
    qualityLabel: String,
    sourceLabel: String,
    audioLang: String?,
    onDismiss: () -> Unit,
) {
    PlayerSidePanel(
        onDismiss = onDismiss,
        headerGlyph = ZaynGlyph.INFO, headerColors = ZaynTiles.about,
        header = { PanelHeaderText(PlayerStrings.STREAM_INFO) },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            val resolutionLabel = if (mediaInfo.videoWidth != null && mediaInfo.videoHeight != null) {
                "${mediaInfo.videoWidth} × ${mediaInfo.videoHeight}"
            } else {
                null
            }
            // (v2.1.52) Each info row wears its Settings tile.
            val rows = listOfNotNull(
                resolutionLabel?.let {
                    Triple(PlayerStrings.INFO_RESOLUTION, it, ZaynGlyph.EYE to ZaynTiles.media)
                },
                qualityLabel.takeIf { it.isNotBlank() }?.let {
                    Triple(PlayerStrings.INFO_QUALITY, it, ZaynGlyph.FILM to ZaynTiles.media)
                },
                sourceLabel.takeIf { it.isNotBlank() }?.let {
                    Triple(PlayerStrings.INFO_SOURCE, it, ZaynGlyph.SERVER to ZaynTiles.providers)
                },
                audioLang?.let {
                    Triple(
                        PlayerStrings.INFO_AUDIO, languageLabelForCode(it),
                        ZaynGlyph.GLOBE to ZaynTiles.language,
                    )
                },
            )
            if (rows.isEmpty()) {
                Text(
                    text = PlayerStrings.NO_STREAM_INFO,
                    color = Color.White.copy(alpha = 0.72f),
                )
            } else {
                rows.forEach { (label, value, tile) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        ZaynIconTile(tile.first, tile.second, size = 28.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = label,
                            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = Color.White.copy(alpha = 0.72f),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = value,
                            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                        )
                    }
                    PlayerPanelDivider()
                }
            }
        }
    }
}
