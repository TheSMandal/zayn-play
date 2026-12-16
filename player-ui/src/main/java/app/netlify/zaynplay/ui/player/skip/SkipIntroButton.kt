package app.netlify.zaynplay.ui.player.skip

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.netlify.zaynplay.ui.player.PlayerStrings
import app.netlify.zaynplay.ui.player.SkipInterval
import app.netlify.zaynplay.ui.player.ZaynPlayerTokens
import app.netlify.zaynplay.ui.player.panelBrush
import kotlinx.coroutines.delay

/**
 * (Phase 5B native Player) Skip Intro button, ported from Nuvio's
 * skip/SkipIntroButton.kt. It appears only when a real provider marker
 * interval is active (the runtime feeds it) — Zayn has no marker feed
 * yet, so the button does not appear in the native player until one is
 * wired (see the port report). Auto-hides 10 s after the controls hide.
 */
@Composable
internal fun SkipIntroButton(
    interval: SkipInterval?,
    skipsToPostCredits: Boolean,
    dismissed: Boolean,
    controlsVisible: Boolean,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var controlsHiddenElapsed by remember { mutableStateOf(false) }
    LaunchedEffect(controlsVisible) {
        if (!controlsVisible) {
            delay(10_000)
            controlsHiddenElapsed = true
        } else {
            controlsHiddenElapsed = false
        }
    }
    val visible = interval != null && !dismissed && (controlsVisible || !controlsHiddenElapsed)
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))),
        exit = fadeOut(tween(150, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(ZaynPlayerTokens.panelBrush(alpha = 0.88f))
                .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(8.dp))
                .clickable(onClick = onSkip)
                .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (skipsToPostCredits) PlayerStrings.SKIP_TO_POST_CREDITS else PlayerStrings.SKIP_INTRO,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
            )
            Icon(
                imageVector = Icons.Outlined.FastForward,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp).padding(start = 4.dp),
            )
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = PlayerStrings.DISMISS,
                tint = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.size(18.dp).clickable(onClick = onDismiss),
            )
        }
    }
}
