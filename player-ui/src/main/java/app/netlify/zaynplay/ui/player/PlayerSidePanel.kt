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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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

/**
 * (Phase 5B native Player) Panel scaffold + shared rows, ported from
 * Nuvio's PlayerSidePanel.kt. The search field is the shared panel search
 * (Nuvio: SearchFieldWithHint — replaced by a plain Material3 TextField
 * with the same hint behaviour; the panel close "X" is always present).
 *
 * (v2.1.29, owner order 2026-12-16) Centered glass card for every
 * player option panel (audio / quality / subtitles / sources /
 * episodes / chapters / stream info): anchored CENTER in landscape
 * and portrait, Smoky Noir glass surface, 20dp corners, hairline
 * border, soft shadow. Presentation animation lives in
 * PlayerOverlayScaffold (fade + scale from center).
 */
@Composable
internal fun PlayerSidePanel(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    // (2026-12-16) Two-column Quality+Server panel needs more width.
    wide: Boolean = false,
    header: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth().fillMaxHeight()) {
        val cardShape = RoundedCornerShape(20.dp)
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = if (wide) 680.dp else 440.dp)
                .fillMaxWidth(
                    if (maxWidth > 500.dp) {
                        if (wide) 0.74f else 0.52f
                    } else {
                        0.92f
                    },
                )
                .heightIn(max = maxHeight * 0.88f)
                .fillMaxHeight(0.88f)
                .shadow(24.dp, cardShape)
                .clip(cardShape)
                .background(ZaynPlayerTokens.panelBrush(alpha = 0.88f))
                .border(1.dp, ZaynPlayerTokens.borderDefault, cardShape)
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                header()
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, PlayerStrings.CLOSE, tint = Color.White)
                }
            }
            content()
        }
    }
}

@Composable
internal fun PanelHeaderText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
        color = Color.White,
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
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) {
                    ZaynPlayerTokens.selectedBrush()
                } else {
                    Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))
                },
            )
            .clickableIncludingFlingStop(onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                ),
                color = if (selected) ZaynPlayerTokens.accent else Color.White,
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
            Icon(
                imageVector = Icons.Outlined.Done,
                contentDescription = null,
                tint = ZaynPlayerTokens.accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
internal fun PlayerPanelDivider() {
    HorizontalDivider(
        color = Color.White.copy(alpha = 0.08f),
        modifier = Modifier.padding(vertical = 4.dp),
    )
}
