package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * (Phase 5B native Player) Stream badges, ported from Nuvio's
 * PlayerBadges.kt (StreamBadge). Nuvio's badge-rule engine (which badge
 * a stream earns: HDR, DV, Atmos, …) is NOT ported — Zayn has no
 * stream-metadata feed for it. The only badge Zayn renders is the
 * quality label chip (e.g. "1080p") fed from stateSnapshot.qualityLabel.
 */
@Composable
internal fun PlayerBadges(
    badges: List<PlayerBadge>,
    modifier: Modifier = Modifier,
) {
    if (badges.isEmpty()) return
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(badges, key = { it.label }) { badge ->
            PlayerBadgeChip(badge)
        }
    }
}

@Composable
private fun PlayerBadgeChip(badge: PlayerBadge) {
    Box(
        modifier = Modifier
            .background(ZaynPlayerTokens.glassBrush(), RoundedCornerShape(6.dp))
            .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp),
    ) {
        Text(
            text = badge.label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
        )
    }
}
