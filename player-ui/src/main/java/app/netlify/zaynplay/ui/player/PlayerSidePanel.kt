package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynLetterTile
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (v2.1.43 owner pick, preview Design 3 "Smoked Black") Every player
 * option popup is the preview popup, same to same: anchored bottom-
 * right above the options bar (right 16 / bottom 118; small widths
 * right 10 / bottom 46, width 212), width 272, radius 22, padding 10,
 * black 48% smoked glass, white 24% hairline border, uppercase 13sp
 * header at 75% opacity, option rows radius 13 / padding 10, selected
 * row grey 38% wash with the preview check on the right. No centre
 * card, no close X (tap outside or the same button again closes, as
 * in the preview). The two-column Quality+Server popup keeps its
 * real server column, so it is wider; everything else is 272.
 */
@Composable
internal fun PlayerSidePanel(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    // (v2.1.52) Settings tile beside the popup title; the smoked
    // panel surface itself stays black over video.
    headerGlyph: ZaynGlyph? = null,
    headerColors: Pair<Color, Color> = ZaynTiles.playback,
    header: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth().fillMaxHeight()) {
        val small = maxWidth < 560.dp
        val popupWidth = when {
            wide -> minOf(560.dp, maxWidth * 0.92f)
            small -> minOf(212.dp, maxWidth * 0.72f)
            else -> minOf(272.dp, maxWidth * 0.78f)
        }
        val bottom = if (small) 46.dp else 118.dp
        val cardShape = RoundedCornerShape(26.dp)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = if (small) 10.dp else 16.dp, bottom = bottom)
                .width(popupWidth)
                .heightIn(max = (maxHeight - bottom - 16.dp).coerceAtLeast(120.dp))
                .shadow(30.dp, cardShape)
                .clip(cardShape)
                .background(Color.Black.copy(alpha = 0.48f), cardShape)
                .border(1.dp, Color.White.copy(alpha = 0.24f), cardShape)
                .padding(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (headerGlyph != null) {
                    ZaynIconTile(headerGlyph, headerColors)
                    Spacer(Modifier.width(10.dp))
                }
                header()
                Spacer(Modifier.weight(1f))
            }
            Box(modifier = Modifier.weight(1f, fill = false)) {
                content()
            }
        }
    }
}

@Composable
internal fun PanelHeaderText(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.bodyMedium.copy(
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        ),
        color = Color.White.copy(alpha = 0.75f),
    )
}

@Composable
internal fun PlayerPanelRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean = false,
    // (v2.1.52) Leading Settings tile (glyph or letter) per row.
    glyph: ZaynGlyph? = null,
    letter: String? = null,
    tileColors: Pair<Color, Color> = ZaynTiles.playback,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) ZaynPlayerTokens.selectedBrush()
                else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)),
            )
            .clickableIncludingFlingStop(onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            glyph != null -> {
                ZaynIconTile(glyph, tileColors)
                Spacer(Modifier.width(10.dp))
            }
            letter != null -> {
                ZaynLetterTile(letter, tileColors) {
                    Text(
                        letter, color = Color.White, fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold, maxLines = 1,
                    )
                }
                Spacer(Modifier.width(10.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = Color.White,
            )
            subtitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f),
                )
            }
        }
        if (selected) {
            Spacer(Modifier.width(10.dp))
            // Selected = green Settings check tile.
            ZaynIconTile(ZaynGlyph.CHECK, ZaynTiles.update, size = 24.dp)
        }
    }
}

@Composable
internal fun PlayerPanelDivider(inset: androidx.compose.ui.unit.Dp = 52.dp) {
    // (v2.1.52) Grouped-list hairline, inset past the row tile.
    HorizontalDivider(
        color = Color.White.copy(alpha = 0.12f),
        modifier = Modifier.padding(start = inset, end = 10.dp),
    )
}
