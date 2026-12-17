package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (Phase 5B native Player) Subtitle style panel, ported from Nuvio's
 * SubtitleStylePanel.kt: delay slider (±60 s, 0.5 s steps — in-memory
 * only, applied to the Compose cue renderer; Zayn's engine has no
 * subtitle-delay API) + appearance (font size, text-colour swatches,
 * background swatches, bold) + reset. The AutoSync section is NOT
 * ported (no auto-sync engine in Zayn). (v2.1.29) Style/delay are
 * held in the runtime and persisted to the Settings subtitle keys
 * (subColor/subSize/subBg/subBold/subDelayMs) by the runtime.
 */
@Composable
internal fun SubtitleStylePanel(
    style: SubtitleStyleState,
    delayMs: Int,
    onStyleChange: (SubtitleStyleState) -> Unit,
    onDelayChange: (Int) -> Unit,
    onBack: () -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxWidth()) {
        item {
            Text(
                text = PlayerStrings.SUBTITLE_DELAY,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(32.dp)
                        .playerTile(ZaynTiles.general, RoundedCornerShape(10.dp))
                        .clickable { onDelayChange(delayMs - 500) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = PlayerIcons.remove,
                        contentDescription = PlayerStrings.SUBTITLE_DELAY_DECREASE,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Slider(
                    value = delayMs.toFloat(),
                    onValueChange = { onDelayChange(it.roundToInt()) },
                    valueRange = SUBTITLE_DELAY_MIN_MS.toFloat()..SUBTITLE_DELAY_MAX_MS.toFloat(),
                    steps = 239,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Box(
                    modifier = Modifier.size(32.dp)
                        .playerTile(ZaynTiles.language, RoundedCornerShape(10.dp))
                        .clickable { onDelayChange(delayMs + 500) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = PlayerIcons.add,
                        contentDescription = PlayerStrings.SUBTITLE_DELAY_INCREASE,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Text(
                text = if (delayMs == 0) PlayerStrings.SUBTITLE_DELAY_NONE else formatSubtitleDelay(delayMs),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        item {
            Text(
                text = PlayerStrings.SUBTITLE_APPEARANCE,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                modifier = Modifier.padding(top = 16.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SubtitleColorSwatches.forEach { swatch ->
                    val isSelected = style.textColor == swatch
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .border(
                                if (isSelected) 2.dp else 1.dp,
                                if (isSelected) ZaynTiles.language.second else Color.White.copy(alpha = 0.3f),
                                CircleShape,
                            )
                            .clickable { onStyleChange(style.copy(textColor = swatch)) },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SubtitleBackgroundColorSwatches.forEach { swatch ->
                    val isSelected = style.backgroundColor == swatch
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .border(
                                if (isSelected) 2.dp else 1.dp,
                                if (isSelected) ZaynTiles.language.second else Color.White.copy(alpha = 0.3f),
                                CircleShape,
                            )
                            .clickable { onStyleChange(style.copy(backgroundColor = swatch)) },
                    )
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                listOf(14 to PlayerStrings.FONT_SMALL, 18 to PlayerStrings.FONT_MEDIUM, 24 to PlayerStrings.FONT_LARGE)
                    .forEach { (sizeSp, label) ->
                        val isSelected = style.fontSizeSp == sizeSp
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    // (v2.1.52) Selected = language tile.
                                    if (isSelected) playerTileBrush(ZaynTiles.language)
                                    else ZaynPlayerTokens.glassBrush(),
                                    RoundedCornerShape(12.dp),
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(12.dp))
                                .clickable { onStyleChange(style.copy(fontSizeSp = sizeSp)) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(text = label, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = PlayerStrings.BOLD,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (style.bold) playerTileBrush(ZaynTiles.update)
                            else ZaynPlayerTokens.glassBrush(),
                            RoundedCornerShape(12.dp),
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(12.dp))
                        .clickable { onStyleChange(style.copy(bold = !style.bold)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = if (style.bold) PlayerStrings.ON else PlayerStrings.OFF,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Text(
                text = PlayerStrings.RESET_APPEARANCE,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = ZaynTiles.language.first,
                modifier = Modifier
                    .padding(top = 20.dp)
                    .clickableIncludingFlingStop { onStyleChange(style.resetAppearance()) },
            )
        }
    }
}
