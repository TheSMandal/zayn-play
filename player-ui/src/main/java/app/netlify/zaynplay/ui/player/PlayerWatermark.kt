package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.ZaynLogo14

/**
 * (Phase 5B native Player) THE ONE ZAYN ADDITION to Nuvio's player:
 * the ZAYN PLAY watermark. Values are EXACTLY the WebView values
 * (zaynplay-app.html:863-871, verified):
 * - (v2.1.63 owner correction) same colours as the Home header
 *   wordmark via ZaynLogo14: "ZAYN" white #FFFFFF, "PLAY" in
 *   the shared logo design 28 teal -> blue gradient
 *   #00D6A4 -> #00C2A8 -> #0A5CFF, both CAPITAL.
 *   (v2.1.55 owner correction) Name only — the play badge before
 *   the name is removed from the watermark.
 * - Montserrat weight 900 (no Montserrat TTF ships in the app, so
 *   FontWeight.Black (900) on the system sans — the closest faithful
 *   rendering; noted as an adaptation in the port report)
 * - size 19sp (v2.3.3 owner: watermark a little bigger so it
 *   reads clearly, not much bigger; native text rendering from
 *   the bundled font, so no quality loss), opacity .95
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
    // (TEST-D2 portrait fix) Phone bottom padding override: the
    // player lifts the watermark above the full-width portrait
    // action row while controls are visible (default = the exact
    // previous 6.dp corner). TV variant ignores it.
    bottomPadding: Dp = 6.dp,
) {
    val (endPadding, variantBottomPadding, fontSize) = when (variant) {
        PlayerWatermarkVariant.Phone -> Triple(14.dp, bottomPadding, 19.sp)
        PlayerWatermarkVariant.Tv -> Triple(30.dp, 104.dp, 11.sp)
    }
    Box(
        modifier = modifier
            .padding(end = endPadding, bottom = variantBottomPadding),
        contentAlignment = Alignment.BottomEnd,
    ) {
        // (v2.1.23 Fix 15) "ZAYN PLAY" with a space; the same annotated
        // string is drawn twice — stroke layer first, fill on top —
        // so the glyphs read a touch bolder without changing weight
        // (already Black 900), colours, position or size. The shadow
        // stays on the fill layer only, so it is not drawn twice.
        ZaynLogo14(
            fontSize = fontSize,
            darkBackground = true,
            alpha = 1f,
            textShadow = Shadow(
                color = Color.Black.copy(alpha = 0.95f),
                offset = Offset(0f, 1f),
                blurRadius = 10f,
            ),
            boldStroke = true,
            showBadge = false,
        )
    }
}
