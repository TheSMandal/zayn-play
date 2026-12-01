package app.netlify.zaynplay.ui.browse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * (v2.1.21) Frosted Glass — Details screen, same design language as the
 * v2.1.20 Frosted Glass Settings (design #12, SettingsFrosted.kt).
 *
 * Tokens below are the gallery's EXACT dark values, verbatim (same source
 * as SettingsFrosted.kt — that file stays the single source of truth for
 * the token VALUES; this file only re-expresses them as a BrowsePalette
 * so the Details screen's shared rows/cards render re-coloured with zero
 * behaviour change):
 *  mesh --bg: radial-gradient(300px 200px at 18% 8%, #ff6b9d, transparent 70%),
 *    radial-gradient(320px 220px at 85% 28%, #4f46e5, transparent 70%),
 *    radial-gradient(280px 220px at 50% 92%, #06b6d4, transparent 70%), base #101018
 *  card glass rgba(255,255,255,.12); surfaces rgba(255,255,255,.10)
 *  ink #ffffff; muted #d6d6ea; accents #ff6b9d / #4f46e5; line rgba(255,255,255,.25)
 *  radii: content card 20px, type pill 999px, action buttons 12px
 *
 * SCOPE: Details ONLY. Nothing in this file is used by Search, List or
 * Library — those keep the standard BrowseDark/LightPalette via
 * BrowseUiHost, and BrowseComponents.kt is byte-identical to v2.1.20.
 * The frosted colours are delivered as a BrowsePalette, so the shared
 * GenreChip / EpisodeRowView / CastFigure / SeasonPicker /
 * BrowseContentCard render unchanged in behaviour, only re-coloured.
 * No behaviour, label, order or flow changes. No new dependency.
 *
 * DARK / LIGHT: the gallery #12 is a dark concept. The light variant is
 * a faithful adaptation on the same tokens (light pastel mesh on a light
 * base, dark text on light glass). Which variant shows follows the app's
 * EXISTING theme mechanism — isSystemInDarkTheme(), the same call
 * BrowseUiHost uses. No new theme mechanism is invented.
 *
 * CONTRAST (standing rule): dark text only on light glass, white text
 * only on darkened mesh (4.5+). Dark: white ink / #d6d6ea muted on the
 * dark mesh; pink accent #ff6b9d is light-on-dark. Light: #101018 ink /
 * #4a4a63 muted on white glass; indigo accent #4f46e5 (~6:1 on white).
 *
 * HONEST LIMITS (see REPORT.md parity list):
 *  - Compose has no CSS backdrop-filter. The "blur" is approximated:
 *    translucent glass over the mesh drawn behind it in the same tree,
 *    so the mesh shows through muted — the same frosted look, not a
 *    true backdrop blur.
 *  - The Settings −34px sheet-overlap is NOT reproduced here: Details
 *    is a LazyColumn, and a negative-offset item leaves a gap before
 *    the next item. The content instead floats as a glass card below
 *    the hero, with the mesh visible around it.
 *  - No Download button is added: the v2.1.20 native Details screen
 *    has none (Trailer + Plan to Watch only). Adding one would be a
 *    new feature, not a restyle.
 */
data class DetailsFrostedTokens(
    val dark: Boolean,
    val meshBase: Color,
    val blobPink: Color,
    val blobIndigo: Color,
    val blobCyan: Color,
    val ink: Color,
    val muted: Color,
    val glassSurface: Color,
    val glassCard: Color,
    val line: Color,
    val accentPink: Color,
    val accentIndigo: Color,
)

@Composable
fun detailsFrostedTokens(): DetailsFrostedTokens {
    val dark = isSystemInDarkTheme()
    return if (dark) {
        DetailsFrostedTokens(
            dark = true,
            meshBase = Color(0xFF101018),
            blobPink = Color(0xFFFF6B9D),
            blobIndigo = Color(0xFF4F46E5),
            blobCyan = Color(0xFF06B6D4),
            ink = Color.White,
            muted = Color(0xFFD6D6EA),
            glassSurface = Color.White.copy(alpha = 0.10f),
            glassCard = Color.White.copy(alpha = 0.12f),
            line = Color.White.copy(alpha = 0.25f),
            accentPink = Color(0xFFFF6B9D),
            accentIndigo = Color(0xFF4F46E5),
        )
    } else {
        // Light variant on the same tokens: pastel mesh on a light base,
        // dark text on light glass.
        DetailsFrostedTokens(
            dark = false,
            meshBase = Color(0xFFF2F3FA),
            blobPink = Color(0xFFFFC9DA),
            blobIndigo = Color(0xFFC9CBF7),
            blobCyan = Color(0xFFBDE9F2),
            ink = Color(0xFF101018),
            muted = Color(0xFF4A4A63),
            glassSurface = Color.White.copy(alpha = 0.60f),
            glassCard = Color.White.copy(alpha = 0.72f),
            line = Color(0xFF101018).copy(alpha = 0.12f),
            accentPink = Color(0xFFD81B60),
            accentIndigo = Color(0xFF4F46E5),
        )
    }
}

/** The frosted accent for text links on glass: pink on the dark mesh,
 * indigo on light glass (the gallery's two accents, each readable in
 * its mode — same choice as SettingsFrosted.kt). */
fun DetailsFrostedTokens.accent(): Color = if (dark) accentPink else accentIndigo

/** The frosted colours as a BrowsePalette, so the shared Details rows
 * render with them. bg is Transparent: the mesh is drawn behind the
 * screen (FrostedDetailsMeshBackground), never painted over. panel is
 * the glass surface (episode rows, season picker), panel2 the glass
 * card (genre chips, trailer / plan-to-watch buttons, cast initials). */
fun frostedBrowsePalette(tokens: DetailsFrostedTokens): BrowsePalette =
    BrowsePalette(
        bg = Color.Transparent,
        panel = tokens.glassSurface,
        panel2 = tokens.glassCard,
        line = tokens.line,
        ink = tokens.ink,
        ink2 = tokens.muted,
        cardBorder = tokens.line,
    )

/** Gradient mesh background: base colour + the three gallery radial
 * blobs at 18%/8% (pink, 300x200), 85%/28% (indigo, 320x220) and
 * 50%/92% (cyan, 280x220), each fading to transparent at 70%. */
@Composable
fun FrostedDetailsMeshBackground(tokens: DetailsFrostedTokens, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize().background(tokens.meshBase)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            fun blob(cxF: Float, cyF: Float, rw: Dp, rh: Dp, color: Color) {
                val cx = w * cxF
                val cy = h * cyF
                val radius = maxOf(rw.toPx(), rh.toPx())
                val brush = Brush.radialGradient(
                    colors = listOf(color, Color.Transparent),
                    center = Offset(cx, cy),
                    radius = radius,
                )
                drawOval(
                    brush = brush,
                    topLeft = Offset(cx - rw.toPx(), cy - rh.toPx()),
                    size = Size(rw.toPx() * 2f, rh.toPx() * 2f),
                )
            }
            blob(0.18f, 0.08f, 150.dp, 100.dp, tokens.blobPink)
            blob(0.85f, 0.28f, 160.dp, 110.dp, tokens.blobIndigo)
            blob(0.50f, 0.92f, 140.dp, 110.dp, tokens.blobCyan)
        }
    }
}

/** One glass container (gallery radius 20px, 1px line border) for a
 * Details section — the content sheet and the Cast card. Callers add
 * their own outer padding via [modifier]; inner padding is 16dp. */
@Composable
fun DetailsGlassCard(tokens: DetailsFrostedTokens, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(tokens.glassCard, RoundedCornerShape(20.dp))
            .border(1.dp, tokens.line, RoundedCornerShape(20.dp))
            .padding(16.dp),
    ) { content() }
}
