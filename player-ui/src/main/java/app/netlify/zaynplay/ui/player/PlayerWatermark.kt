package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * (Phase 5B native Player) THE ONE ZAYN ADDITION to Nuvio's player:
 * the ZAYN PLAY watermark. Values are EXACTLY the WebView values
 * (zaynplay-app.html:863-871, verified):
 * - text "ZAYN" white + "PLAY" red #FF5147
 * - Montserrat weight 900 (no Montserrat TTF ships in the app, so
 *   FontWeight.Black (900) on the system sans — the closest faithful
 *   rendering; noted as an adaptation in the port report)
 * - size 17sp, letterSpacing .1em, opacity .95
 * - text-shadow 0 1px 8px rgba(0,0,0,.85), 0 0 2px rgba(0,0,0,.9)
 * - position absolute right 14px bottom 10px, pointer-events none
 * - z-index ABOVE controls/menus/sheets (z 95 in the WebView) — in
 *   Compose it is drawn last, on top of the controls layer, so it stays
 *   visible when the controls auto-hide.
 * (v2.1.23 Fix 15) The text is "ZAYN PLAY" WITH a space (the port
 * dropped it — "ZAYN"+"PLAY" rendered as "ZAYNPLAY"). Weight is
 * already Black (900), the maximum, so "a bit more bold" is done by
 * drawing the text twice: a thin same-colour stroke layer under the
 * normal fill (stroke ≈ 8% of the font size, round joins). Colours,
 * position and size are unchanged.
 * TV variant (HTML:200-201): right 30px, bottom clamp(104px, 5.42vw,
 * 208px), font-size clamp(11px, 0.84vw, 32px); controls-hidden: bottom
 * clamp(8px, 0.52vw, 20px). The phone values above are the default;
 * the host may pass the TV variant via [PlayerWatermarkVariant].
 */
internal enum class PlayerWatermarkVariant {
    Phone,
    Tv,
}

@Composable
internal fun PlayerWatermark(
    variant: PlayerWatermarkVariant = PlayerWatermarkVariant.Phone,
    modifier: Modifier = Modifier,
) {
    val (endPadding, bottomPadding, fontSize) = when (variant) {
        PlayerWatermarkVariant.Phone -> Triple(14.dp, 10.dp, 17.sp)
        PlayerWatermarkVariant.Tv -> Triple(30.dp, 104.dp, 11.sp)
    }
    Box(
        modifier = modifier
            .padding(end = endPadding, bottom = bottomPadding),
        contentAlignment = Alignment.BottomEnd,
    ) {
        // (v2.1.23 Fix 15) "ZAYN PLAY" with a space; the same annotated
        // string is drawn twice — stroke layer first, fill on top —
        // so the glyphs read a touch bolder without changing weight
        // (already Black 900), colours, position or size. The shadow
        // stays on the fill layer only, so it is not drawn twice.
        val watermarkText = buildAnnotatedString {
            withStyle(SpanStyle(color = Color.White.copy(alpha = 0.95f))) { append("ZAYN ") }
            withStyle(SpanStyle(color = Color(0xFFBFBFBF).copy(alpha = 0.95f))) { append("PLAY") } // (v2.1.30 B&W)
        }
        val letterSpacing = (fontSize.value * 0.1f).sp
        Text(
            text = watermarkText,
            fontSize = fontSize,
            fontWeight = FontWeight.Black,
            letterSpacing = letterSpacing,
            style = androidx.compose.material3.MaterialTheme.typography.bodyLarge.copy(
                drawStyle = Stroke(
                    width = fontSize.value * 0.08f,
                    join = StrokeJoin.Round,
                ),
            ),
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = watermarkText,
            fontSize = fontSize,
            fontWeight = FontWeight.Black,
            letterSpacing = letterSpacing,
            style = androidx.compose.material3.MaterialTheme.typography.bodyLarge.copy(
                // WebView has two shadows (0 1px 8px rgba(0,0,0,.85) + 0 0 2px
                // rgba(0,0,0,.9)); Compose Shadow supports one — the 8px one
                // dominates and is kept verbatim.
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.85f),
                    offset = Offset(0f, 1f),
                    blurRadius = 8f,
                ),
            ),
            maxLines = 1,
            softWrap = false,
        )
    }
}
