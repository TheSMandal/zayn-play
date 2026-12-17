package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SliderDefaults
import app.netlify.zaynplay.ui.home.glassSurface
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
@OptIn(ExperimentalMaterial3Api::class)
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
                    modifier = Modifier.size(44.dp)
                        .glassSurface(CircleShape, elevation = 8.dp, forceDark = true)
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
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.32f),
                    ),
                    thumb = {
                        Box(
                            Modifier.size(17.dp).clip(CircleShape)
                                .background(Color.White, CircleShape),
                        )
                    },
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Box(
                    modifier = Modifier.size(44.dp)
                        .glassSurface(CircleShape, elevation = 8.dp, forceDark = true)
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
                color = PlayerGold,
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
                                if (isSelected) ZaynPlayerTokens.accent else Color.White.copy(alpha = 0.3f),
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
                                if (isSelected) ZaynPlayerTokens.accent else Color.White.copy(alpha = 0.3f),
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
                                .weight(1f).height(38.dp)
                                .then(
                                    if (isSelected) Modifier.clip(RoundedCornerShape(999.dp))
                                        .background(Color.White.copy(alpha = 0.28f), RoundedCornerShape(999.dp))
                                        .border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                                    else Modifier.glassSurface(RoundedCornerShape(999.dp), elevation = 6.dp, forceDark = true),
                                )
                                .clickable { onStyleChange(style.copy(fontSizeSp = sizeSp)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) PlayerGold else Color.White,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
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
                // (Liquid Glass v6) iOS toggle 51x31, green on.
                Box(
                    modifier = Modifier.size(width = 51.dp, height = 31.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (style.bold) Color(0xFF30D158)
                            else Color(0xFF787880).copy(alpha = 0.35f),
                            RoundedCornerShape(999.dp),
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                        .clickable { onStyleChange(style.copy(bold = !style.bold)) },
                ) {
                    Box(
                        modifier = Modifier
                            .offset(x = if (style.bold) 22.dp else 2.dp, y = 2.dp)
                            .size(27.dp).clip(CircleShape)
                            .background(Color.White, CircleShape),
                    )
                }
            }
            Box(
                modifier = Modifier.padding(top = 20.dp).height(38.dp)
                    .glassSurface(RoundedCornerShape(999.dp), elevation = 8.dp, forceDark = true)
                    .clickableIncludingFlingStop { onStyleChange(style.resetAppearance()) }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = PlayerStrings.RESET_APPEARANCE,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = PlayerGold,
                )
            }
        }
    }
}
