package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
        header = { PanelHeaderText(PlayerStrings.STREAM_INFO) },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            val resolutionLabel = if (mediaInfo.videoWidth != null && mediaInfo.videoHeight != null) {
                "${mediaInfo.videoWidth} × ${mediaInfo.videoHeight}"
            } else {
                null
            }
            val rows = listOfNotNull(
                resolutionLabel?.let { PlayerStrings.INFO_RESOLUTION to it },
                qualityLabel.takeIf { it.isNotBlank() }?.let { PlayerStrings.INFO_QUALITY to it },
                sourceLabel.takeIf { it.isNotBlank() }?.let { PlayerStrings.INFO_SOURCE to it },
                audioLang?.let { PlayerStrings.INFO_AUDIO to languageLabelForCode(it) },
            )
            if (rows.isEmpty()) {
                Text(
                    text = PlayerStrings.NO_STREAM_INFO,
                    color = Color.White.copy(alpha = 0.72f),
                )
            } else {
                rows.forEach { (label, value) ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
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
