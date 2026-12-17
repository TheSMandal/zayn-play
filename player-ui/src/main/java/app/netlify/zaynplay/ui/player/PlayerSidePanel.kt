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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.glassSheetBrush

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
        val cardShape = RoundedCornerShape(32.dp)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = if (small) 10.dp else 16.dp, bottom = bottom)
                .width(popupWidth)
                .heightIn(max = (maxHeight - bottom - 16.dp).coerceAtLeast(120.dp))
                .shadow(30.dp, cardShape)
                .clip(cardShape)
                .background(glassSheetBrush(forceDark = true), cardShape)
                .border(1.dp, Color.White.copy(alpha = 0.45f), cardShape)
                .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
        ) {
            Box(
                modifier = Modifier.align(Alignment.CenterHorizontally)
                    .size(width = 44.dp, height = 5.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.4f), RoundedCornerShape(999.dp)),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) Color.White.copy(alpha = 0.20f) else Color.Transparent,
                RoundedCornerShape(16.dp),
            )
            .then(if (selected) Modifier.border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(16.dp)) else Modifier)
            .clickableIncludingFlingStop(onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = if (selected) PlayerGold else Color.White,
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
            Icon(
                imageVector = PlayerIcons.check,
                contentDescription = null,
                tint = PlayerGold,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun PlayerPanelDivider() {
    // (Liquid Glass v6) Inset hairline between flat grouped rows.
    Box(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp)
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.14f)),
    )
}
