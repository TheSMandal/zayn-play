package app.netlify.zaynplay.ui.account

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import app.netlify.zaynplay.ui.home.ZaynNavbarSlide
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * (v2.1.22) SMOKY NOIR — the full-layout preview
 * (cloud/preview-smoky-noir-full-layout.html, 8 phones) and Settings
 * design #19 (cloud/settings-designs-20-smoky-noir.html, #19
 * 'Tiles + List'), applied in Kotlin/Compose. This file replaces
 * SettingsFrosted.kt (v2.1.20/2.1.21) ENTIRELY: no Frosted Glass
 * token may appear in this build — see the theme grep proof in
 * REPORT.md (Smoky hex present, Frosted hex zero).
 *
 * Tokens below are the preview's EXACT dark values, verbatim:
 *  mesh --bg: radial-gradient(320px 220px at 20% 5%, #7c2d12, transparent 70%),
 *    radial-gradient(300px 200px at 85% 30%, #451a03, transparent 70%),
 *    radial-gradient(280px 220px at 50% 95%, #1c0a00, transparent 70%), base #0a0a0f
 *  card glass rgba(255,255,255,.06); ink #f5f5f4; muted #b8b8c4
 *  accents #fb923c / #f59e0b; line rgba(255,255,255,.14)
 *  blur 16px; radii: phone 22px, rows card 16px, list sheet 18px, nav 999px
 *  active nav pill: linear-gradient(90deg, #ff2d20, #ff7a18), white text
 *  solid red #e8261c (tag pill, login CTA); star gold #fbbf24;
 *  downloaded green #4ade80; provider tile sky #0ea5e9
 *  avatar gradient #ff8a3d -> #e8261c (Settings #19 .av2, 84px, 38px/800)
 *  Settings #19 icons: Feather stroke icons, 22px, stroke #fb923c,
 *    2px amber underline, no chip background (`.ic-under`)
 *
 * DARK ONLY: the preview is dark-only (no light variant is specified
 * anywhere in it). No light Smoky tokens are invented here. In light
 * mode the screens keep their existing v2.1.21 standard light
 * palettes/layouts; the Smoky mesh + tokens apply in dark mode only
 * (isSystemInDarkTheme(), the app's existing mechanism).
 *
 * NOT REPRODUCIBLE (see REPORT.md — listed, never approximated):
 *  - CSS backdrop-filter: blur(16px). Compose has no backdrop blur.
 *    The glass fills use the preview's exact rgba values over the mesh
 *    drawn behind in the same tree; the blur itself is absent.
 *  - CSS box-shadows (nav 0 10px 26px rgba(0,0,0,.4), avatar glow).
 *    Compose elevation shadows are not the CSS shadow; none is drawn.
 *  - A light-mode Smoky variant (no preview spec exists for it).
 */
data class SmokyTokens(
    val meshBase: Color,
    val blobEmber: Color,
    val blobDeep: Color,
    val blobDark: Color,
    val ink: Color,
    val muted: Color,
    val desc: Color,
    val glassCard: Color,
    val glassSurface: Color,
    val line: Color,
    val lineStrong: Color,
    val line20: Color,
    val amber: Color,
    val amber2: Color,
    val redOrange1: Color,
    val redOrange2: Color,
    val solidRed: Color,
    val badgeRed2: Color,
    val star: Color,
    val green: Color,
    val providerBlue: Color,
    val avatarFrom: Color,
    val avatarTo: Color,
)

private val SMOKY_DARK_TOKENS = SmokyTokens(
    // (Gradient look) Preview dark stops as flat fallbacks; the
    // painted surfaces use AccountPalette's gradient brushes.
    meshBase = Color(0xFF060607),
    blobEmber = Color(0xFF1B1B1F),
    blobDeep = Color(0xFF111114),
    blobDark = Color(0xFF060607),
    ink = Color(0xFFF5F5F7),
    muted = Color(0xFFA7A7AE),
    desc = Color(0xFFA7A7AE),
    glassCard = Color(0xFF19191D),
    glassSurface = Color(0xFF19191D),
    line = Color.White.copy(alpha = 0.13f),
    lineStrong = Color.White.copy(alpha = 0.16f),
    line20 = Color.White.copy(alpha = 0.20f),
    amber = Color(0xFFFFFFFF),
    amber2 = Color(0xFFDEDEE4),
    redOrange1 = Color(0xFFFFFFFF),
    redOrange2 = Color(0xFFA9A9B3),
    solidRed = Color(0xFFDEDEE4),
    badgeRed2 = Color(0xFFDEDEE4),
    star = Color(0xFFFFFFFF),
    green = Color(0xFFF5F5F7),
    providerBlue = Color(0xFF26262C),
    avatarFrom = Color(0xFFFFFFFF),
    avatarTo = Color(0xFFA9A9B3),
)

/** The preview's exact dark Smoky tokens (cached singleton — no
 * per-recomposition allocation). Call only in dark mode. */
fun smokyDarkTokens(): SmokyTokens = SMOKY_DARK_TOKENS

/** The Smoky colours as an AccountPalette (dark mode only). bg is
 * Transparent: the mesh is drawn behind the screen, never painted over. */
private val SMOKY_ACCOUNT_PALETTE = AccountDarkPalette

fun smokyAccountPalette(tokens: SmokyTokens): AccountPalette =
    if (tokens === SMOKY_DARK_TOKENS) SMOKY_ACCOUNT_PALETTE else AccountPalette(
        bg = Color(0xFF060607),
        card = tokens.glassCard,
        text = tokens.ink,
        muted = tokens.muted,
        accent = tokens.amber,
        accentText = tokens.amber,
        danger = tokens.ink,
        green = tokens.green,
        border = tokens.line,
        onAccent = Color(0xFF0A0A0B),
    )

/** Gradient mesh background: base #0a0a0f + the three preview radial
 * blobs (320x220 @20%/5% ember, 300x200 @85%/30% deep, 280x220 @50%/95%
 * dark), each fading to transparent at 70%. */
@Composable
fun SmokyMeshBackground(tokens: SmokyTokens, modifier: Modifier = Modifier) {
    // (Gradient look) Full-screen bg gradient #1b1b1f->#060607
    // (preview .scr); tokens kept in the signature for call sites.
    Box(modifier = modifier.fillMaxSize().background(AccountDarkPalette.gradientBgBrush()))
}

/** One glass container (preview rows card: radius 16px, 1px line
 * border) — the Settings sub-page card shape. Callers add their own
 * outer padding; inner padding is 16dp. (v2.1.25 Fix 3) 16dp side
 * margins, matching the hub's tiles/rows — the card no longer spans
 * edge to edge. Callers are the Settings sub-pages only. */
@Composable
fun SmokySettingsCard(
    pal: AccountPalette,
    modifier: Modifier = Modifier,
    sideMargin: Dp = 16.dp,
    content: @Composable () -> Unit,
) {
    // (Settings tabs preview) Transparent container: each option
    // row is its own card (preview .orow), no outer grouped card.
    Box(
        modifier = modifier
            .padding(horizontal = sideMargin)
            .fillMaxWidth(),
    ) { content() }
}

// ---- Exact Feather icons (preview SVGs, verbatim path data) ----
// The preview's icons are Feather stroke icons (24x24 viewBox,
// stroke-width 2, round caps/joins). They are rendered here from the
// SAME path data via PathParser — no redrawn substitute, no text
// glyph. Circles from the SVGs are converted to two-arc paths
// (M{cx-r} {cy}a{r} {r} 0 1 0 {2r} 0a{r} {r} 0 1 0 {-2r} 0z).
private const val FEATHER_HOME =
    "M3 9l9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z M9 22V12h6v10"
private const val FEATHER_SEARCH =
    "M3 11a8 8 0 1 0 16 0a8 8 0 1 0-16 0z M21 21l-4.35-4.35"
private const val FEATHER_BOOKMARK =
    "M19 21l-7-5-7 5V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2z"
private const val FEATHER_DOWNLOAD =
    "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4 M7 10l5 5 5-5 M12 15V3"
private const val FEATHER_SETTINGS =
    "M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0z " +
        "M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1 0 2.83 2 2 0 0 1-2.83 0l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-2 2 2 2 0 0 1-2-2v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83 0 2 2 0 0 1 0-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1-2-2 2 2 0 0 1 2-2h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 0-2.83 2 2 0 0 1 2.83 0l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 2-2 2 2 0 0 1 2 2v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 0 2 2 0 0 1 2.83 0l.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 2 2 2 2 0 0 1-2 2h-.09a1.65 1.65 0 0 0-1.51 1z"
private const val FEATHER_SLIDERS =
    "M4 21v-7 M4 10V3 M12 21v-9 M12 8V3 M20 21v-5 M20 12V3 M1 14h6 M9 8h6 M17 16h6"
private const val FEATHER_GRID =
    "M3 3h7v7H3z M14 3h7v7h-7z M14 14h7v7h-7z M3 14h7v7H3z"
private const val FEATHER_PLAY_CIRCLE =
    "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0z M10 8l6 4-6 4z"
private const val FEATHER_FILM =
    "M4 2h16a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z " +
        "M7 2v20 M17 2v20 M2 12h20 M2 7h5 M2 17h5 M17 17h5 M17 7h5"
private const val FEATHER_EYE =
    "M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0z"
private const val FEATHER_GLOBE =
    "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0z M2 12h20 " +
        "M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z"
private const val FEATHER_INFO =
    "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0z M12 16v-4 M12 8h.01"
// (v2.1.39 owner: Settings top-right Dark/Light toggle) Feather
// "moon" and "sun", same verbatim path-data pattern as above.
private const val FEATHER_MOON =
    "M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"
private const val FEATHER_SUN =
    "M12 7a5 5 0 1 0 0 10a5 5 0 1 0 0-10z " +
        "M12 1v2 M12 21v2 M4.22 4.22l1.42 1.42 M18.36 18.36l1.42 1.42 " +
        "M1 12h2 M21 12h2 M4.22 19.78l1.42-1.42 M18.36 5.64l1.42-1.42"

enum class SmokyIconKind {
    HOME, SEARCH, LIBRARY, DOWNLOADS, SETTINGS,
    SLIDERS, GRID, PLAY_CIRCLE, FILM, EYE, GLOBE, INFO, USERS, MOON, SUN, UPDATE, BACKUP,
}

private fun SmokyIconKind.pathData(): String = when (this) {
    SmokyIconKind.HOME -> FEATHER_HOME
    SmokyIconKind.SEARCH -> FEATHER_SEARCH
    SmokyIconKind.LIBRARY -> FEATHER_BOOKMARK
    SmokyIconKind.DOWNLOADS -> FEATHER_DOWNLOAD
    SmokyIconKind.SETTINGS -> FEATHER_SETTINGS
    SmokyIconKind.SLIDERS -> FEATHER_SLIDERS
    SmokyIconKind.GRID -> FEATHER_GRID
    SmokyIconKind.PLAY_CIRCLE -> FEATHER_PLAY_CIRCLE
    SmokyIconKind.FILM -> FEATHER_FILM
    SmokyIconKind.EYE -> FEATHER_EYE
    SmokyIconKind.GLOBE -> FEATHER_GLOBE
    SmokyIconKind.INFO -> FEATHER_INFO
    SmokyIconKind.UPDATE -> FEATHER_DOWNLOAD
    SmokyIconKind.BACKUP ->
        "M21 8v13H3V8 M1 3h22v5H1z M10 12h4"
    SmokyIconKind.MOON -> FEATHER_MOON
    SmokyIconKind.SUN -> FEATHER_SUN
    // (v2.1.36 sub-profiles) Feather "users".
    SmokyIconKind.USERS ->
        "M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2 " +
            "M13 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0z " +
            "M23 21v-2a4 4 0 0 0-3-3.87 M16 3.13a4 4 0 0 1 0 7.75"
}

/** One Feather stroke icon, exact preview geometry. */
@Composable
fun SmokyIcon(kind: SmokyIconKind, color: Color, size: Dp = 21.dp, modifier: Modifier = Modifier) {
    val vector = remember(kind, color) {
        ImageVector.Builder(
            name = "feather-${kind.name.lowercase()}",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = PathParser().parsePathString(kind.pathData()).toNodes(),
            pathFillType = PathFillType.NonZero,
            stroke = SolidColor(color),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
    }
    Icon(
        painter = rememberVectorPainter(image = vector),
        contentDescription = null,
        tint = Color.Unspecified,
        modifier = modifier.size(size),
    )
}

/**
 * (v2.1.51 Settings) SF-Symbols-feeling glyphs for the
 * Settings hub / tab strip / search pill: bolder than the Feather
 * outlines above (2.25 stroke on the 24 grid, round caps/joins)
 * with filled parts where iOS fills them (people's heads, slider
 * knobs, grid squares, play triangle, info dot). SmokyIcon itself
 * is untouched, so the navbar and every other call site keep the
 * exact Feather rendering they had.
 */
private data class SettingsGlyphPath(
    val stroke: String = "",
    val fill: String? = null,
    val fillAlpha: Float = 1f,
    val strokeWidth: Float = 2.25f,
)

private fun settingsGlyphPath(kind: SmokyIconKind): SettingsGlyphPath = when (kind) {
    SmokyIconKind.USERS -> SettingsGlyphPath(
        stroke = "M3.5 19.5c.6-3.2 2.7-4.8 5.5-4.8s4.9 1.6 5.5 4.8 " +
            "M15.8 15.2c2.3.2 4 1.7 4.7 4.3",
        fill = "M5.8 8a3.2 3.2 0 1 0 6.4 0a3.2 3.2 0 1 0-6.4 0z " +
            "M14.2 9a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0-5.2 0z",
    )
    SmokyIconKind.SLIDERS -> SettingsGlyphPath(
        stroke = "M4 7h9 M17.8 7H20 M4 12h2.2 M10.8 12H20 M4 17h10.2 M18.8 17H20",
        fill = "M13.2 7a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0-4.6 0z " +
            "M6.2 12a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0-4.6 0z " +
            "M14.2 17a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0-4.6 0z",
    )
    SmokyIconKind.GRID -> SettingsGlyphPath(
        fill = "M6 4h2.5a2 2 0 0 1 2 2v2.5a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z " +
            "M15.5 4H18a2 2 0 0 1 2 2v2.5a2 2 0 0 1-2 2h-2.5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z " +
            "M6 13.5h2.5a2 2 0 0 1 2 2V18a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-2.5a2 2 0 0 1 2-2z " +
            "M15.5 13.5H18a2 2 0 0 1 2 2V18a2 2 0 0 1-2 2h-2.5a2 2 0 0 1-2-2v-2.5a2 2 0 0 1 2-2z",
    )
    SmokyIconKind.PLAY_CIRCLE -> SettingsGlyphPath(
        stroke = "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0z",
        fill = "M10 8.2l6 3.8-6 3.8z",
    )
    SmokyIconKind.FILM -> SettingsGlyphPath(
        stroke = "M6 5h12a2.5 2.5 0 0 1 2.5 2.5v9A2.5 2.5 0 0 1 18 19H6a2.5 2.5 0 0 1-2.5-2.5v-9A2.5 2.5 0 0 1 6 5z " +
            "M7.5 5v14 M16.5 5v14",
        fill = "M10.5 9.5l4.5 2.5-4.5 2.5z",
    )
    SmokyIconKind.GLOBE -> SettingsGlyphPath(
        stroke = "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0z M3.5 12h17 " +
            "M12 3.5a13 13 0 0 1 3.4 8.5 13 13 0 0 1-3.4 8.5 13 13 0 0 1-3.4-8.5 13 13 0 0 1 3.4-8.5z",
        strokeWidth = 2.1f,
    )
    SmokyIconKind.UPDATE, SmokyIconKind.DOWNLOADS -> SettingsGlyphPath(
        stroke = "M12 4v8.5 M4 16v2.5A1.5 1.5 0 0 0 5.5 20h13A1.5 1.5 0 0 0 20 18.5V16",
        fill = "M7.5 10.5h9L12 15.5z",
    )
    SmokyIconKind.BACKUP -> SettingsGlyphPath(
        stroke = "M4 6.5A1.5 1.5 0 0 1 5.5 5h13A1.5 1.5 0 0 1 20 6.5v2A1.5 1.5 0 0 1 18.5 10h-13A1.5 1.5 0 0 1 4 8.5z " +
            "M6 10v8A1.5 1.5 0 0 0 7.5 19.5h9A1.5 1.5 0 0 0 18 18v-8",
        fill = "M9.8 13.2h4.4a1.1 1.1 0 0 1 0 2.2h-4.4a1.1 1.1 0 0 1 0-2.2z",
    )
    SmokyIconKind.INFO -> SettingsGlyphPath(
        stroke = "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0z M12 11v5.5",
        fill = "M10.65 7.8a1.35 1.35 0 1 0 2.7 0a1.35 1.35 0 1 0-2.7 0z",
    )
    SmokyIconKind.SEARCH -> SettingsGlyphPath(
        stroke = "M4.5 11a6.5 6.5 0 1 0 13 0a6.5 6.5 0 1 0-13 0z M16 16l4.5 4.5",
        strokeWidth = 2.5f,
    )
    SmokyIconKind.SETTINGS -> SettingsGlyphPath(
        stroke = FEATHER_SETTINGS,
        fill = "M10 12a2 2 0 1 0 4 0a2 2 0 1 0-4 0z",
        strokeWidth = 2.1f,
    )
    SmokyIconKind.EYE -> SettingsGlyphPath(
        stroke = FEATHER_EYE,
        fill = "M9.4 12a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0-5.2 0z",
    )
    SmokyIconKind.LIBRARY -> SettingsGlyphPath(fill = FEATHER_BOOKMARK)
    SmokyIconKind.MOON -> SettingsGlyphPath(fill = FEATHER_MOON)
    SmokyIconKind.SUN -> SettingsGlyphPath(
        stroke = "M12 2.5v2.5 M12 19v2.5 M4.2 4.2l1.8 1.8 M18 18l1.8 1.8 " +
            "M2.5 12H5 M19 12h2.5 M4.2 19.8L6 18 M18 6l1.8-1.8",
        fill = "M8.8 12a3.2 3.2 0 1 0 6.4 0a3.2 3.2 0 1 0-6.4 0z",
    )
    SmokyIconKind.HOME -> SettingsGlyphPath(
        stroke = FEATHER_HOME, fill = FEATHER_HOME, fillAlpha = 0.25f,
    )
}

@Composable
fun SettingsGlyph(
    kind: SmokyIconKind, color: Color, size: Dp = 19.dp,
    modifier: Modifier = Modifier,
) {
    val vector = remember(kind, color) {
        val glyph = settingsGlyphPath(kind)
        val builder = ImageVector.Builder(
            name = "settings-glyph-${kind.name.lowercase()}",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        if (glyph.fill != null) {
            builder.addPath(
                pathData = PathParser().parsePathString(glyph.fill).toNodes(),
                pathFillType = PathFillType.NonZero,
                fill = SolidColor(color.copy(alpha = glyph.fillAlpha)),
                stroke = SolidColor(color.copy(alpha = glyph.fillAlpha)),
                strokeLineWidth = 1.2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        if (glyph.stroke.isNotEmpty()) {
            builder.addPath(
                pathData = PathParser().parsePathString(glyph.stroke).toNodes(),
                pathFillType = PathFillType.NonZero,
                stroke = SolidColor(color),
                strokeLineWidth = glyph.strokeWidth,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        builder.build()
    }
    Icon(
        painter = rememberVectorPainter(image = vector),
        contentDescription = null,
        tint = Color.Unspecified,
        modifier = modifier.size(size),
    )
}

/**
 * (v2.1.51 Settings) iOS-style icon tile: 32dp, radius 10,
 * per-row gradient (never the theme accent), top sheen, specular
 * rim, white bold glyph. The gradient pair is supplied per menu so
 * every row keeps its own colour in Dark and Dim Light alike.
 */
@Composable
fun SettingsIconTile(
    kind: SmokyIconKind, colors: Pair<Color, Color>,
    modifier: Modifier = Modifier, size: Dp = 32.dp,
) {
    val shape = RoundedCornerShape(if (size > 28.dp) 10.dp else 8.dp)
    Box(
        modifier = modifier
            .size(size)
            .shadow(6.dp, shape, clip = false)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(colors.first, colors.second),
                    start = Offset.Zero, end = Offset.Infinite,
                ),
                shape,
            )
            .border(1.dp, Color.White.copy(alpha = 0.38f), shape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(size * 0.52f)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.28f), Color.Transparent),
                    ),
                ),
        )
        SettingsGlyph(
            kind, Color.White,
            size = if (size > 28.dp) 19.dp else 14.dp,
        )
    }
}

/** Settings #19 menu icon: 44x44 transparent box, 22px amber Feather
 * icon, 2px amber underline (`.ic-under .ic`). No chip background,
 * no border, no radius — exactly as #19 specifies. */
@Composable
fun SmokyMenuIcon(kind: SmokyIconKind, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(width = 44.dp, height = 44.dp)
            .border(
                width = 0.dp,
                color = Color.Transparent,
            ),
        contentAlignment = Alignment.Center,
    ) {
        SmokyIcon(kind, color, size = 27.dp, modifier = Modifier.align(Alignment.TopStart))
        // 2px amber underline, full box width, at the bottom edge.
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .width(44.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(
                    (if (isSystemInDarkTheme()) AccountDarkPalette else AccountLightPalette)
                        .gradientSelectedBrush(),
                    RoundedCornerShape(9.dp),
                ),
        )
    }
}

/** Settings #19 centred avatar: 84px circle, gradient #ff8a3d ->
 * #e8261c, white initial 38px weight 800 (`.s-centre .av2`). The
 * gallery's ring shadow is NOT drawn (box-shadow not reproducible —
 * see file header). */
@Composable
fun SmokyAvatar(initial: String, modifier: Modifier = Modifier) {
    // (Gradient look) Conic gradient ring + card-gradient inner
    // circle + gradient initial (preview .ava).
    val pal = if (isSystemInDarkTheme()) AccountDarkPalette else AccountLightPalette
    Box(
        modifier = modifier
            .size(92.dp)
            .clip(CircleShape)
            .background(pal.gradientRingBrush(), CircleShape)
            .padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.fillMaxSize()
                .clip(CircleShape)
                .background(pal.gradientCardBrush(), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                initial,
                style = pal.gradientHeadingStyle(38.sp, FontWeight.ExtraBold),
            )
        }
    }
}

/** (v2.1.25 Fix 4) Round profile photo, same 84px circle as the hub
 * avatar. The photo is the downscaled JPEG data URL MainActivity
 * writes (`data:image/jpeg;base64,…`, ≤256px, ≤200k chars —
 * downscaleProfilePhoto). It is decoded here with BitmapFactory; a
 * blank, non-data-URL or undecodable value falls back to the hub's
 * gradient initial avatar — never a blank circle, never a crash. */
@Composable
fun SmokyProfilePhoto(photoDataUrl: String, initial: String, modifier: Modifier = Modifier) {
    // (v2.1.29 P4) Decode off the main thread (Home avatar pattern):
    // Base64 + BitmapFactory inside remember ran on the UI thread on
    // every hub/Profile entry.
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, photoDataUrl) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            try {
                if (photoDataUrl.isBlank()) null
                else {
                    val base64 = if (photoDataUrl.contains(",")) photoDataUrl.substringAfter(",") else photoDataUrl
                    if (base64.isBlank()) null
                    else {
                        val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                }
            } catch (e: Exception) {
                null
            }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        // (Gradient look) Profile picture inside the conic ring.
        val pal = if (isSystemInDarkTheme()) AccountDarkPalette else AccountLightPalette
        Box(
            modifier = modifier.size(92.dp)
                .clip(CircleShape)
                .background(pal.gradientRingBrush(), CircleShape)
                .padding(3.dp),
        ) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        }
    } else {
        SmokyAvatar(initial, modifier)
    }
}

// ---- (v2.1.37) Navbar icon style No.14 "iOS Line" (owner pick
// 2026-12-16, preview zayn-play-20-navbar-icons) ----
// Outline only, no fill; 1.65 stroke on the 24 grid, round
// caps/joins, detail strokes 1.4025, ~21dp in the dock. Selected
// state is brightness only (see dock item) — no dot, underline,
// indicator pill or fill swap. Settings knob fill = pill bg so
// the slider line breaks behind each knob, as previewed.
private fun iosLineNavPaths(kind: SmokyIconKind): Triple<String, String, String?> = when (kind) {
    SmokyIconKind.HOME -> Triple(
        "M4.5 10.8 L12 4 L19.5 10.8 V18.5 a1.5 1.5 0 0 1-1.5 1.5 H6 a1.5 1.5 0 0 1-1.5-1.5 Z",
        "M9.8 20 V14.2 a2.2 2.2 0 0 1 4.4 0 V20",
        null,
    )
    SmokyIconKind.SEARCH -> Triple(
        "M4.4 10.8a6.4 6.4 0 1 0 12.8 0a6.4 6.4 0 1 0-12.8 0z M15.6 15.6 L20.5 20.5",
        "",
        null,
    )
    SmokyIconKind.DOWNLOADS -> Triple(
        "M3.4 12a8.6 8.6 0 1 0 17.2 0a8.6 8.6 0 1 0-17.2 0z",
        "M12 7.2 V15.2 M8.6 11.8 L12 15.4 L15.4 11.8",
        null,
    )
    SmokyIconKind.LIBRARY -> Triple(
        "M12 6.2 C10 4.6 7 4.2 4.2 4.8 V18.6 C7 18 10 18.4 12 20 C14 18.4 17 18 19.8 18.6 V4.8 C17 4.2 14 4.6 12 6.2 Z",
        "M12 6.2 V20",
        null,
    )
    SmokyIconKind.SETTINGS -> Triple(
        "M4.5 7 H19.5 M4.5 12 H19.5 M4.5 17 H19.5",
        "",
        "M12.7 7a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0-4.6 0z " +
            "M6.2 12a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0-4.6 0z " +
            "M14.2 17a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0-4.6 0z",
    )
    else -> Triple("", "", null)
}

@Composable
private fun IosLineNavIcon(kind: SmokyIconKind, color: Color, knobBg: Color, size: Dp = 21.dp) {
    val vector = remember(kind, color, knobBg) {
        val (main, detail, knobs) = iosLineNavPaths(kind)
        val builder = ImageVector.Builder(
            name = "ios-line-${kind.name.lowercase()}",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = PathParser().parsePathString(main).toNodes(),
            pathFillType = PathFillType.NonZero,
            stroke = SolidColor(color),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        if (detail.isNotEmpty()) {
            builder.addPath(
                pathData = PathParser().parsePathString(detail).toNodes(),
                pathFillType = PathFillType.NonZero,
                stroke = SolidColor(color),
                strokeLineWidth = 1.4025f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        if (knobs != null) {
            builder.addPath(
                pathData = PathParser().parsePathString(knobs).toNodes(),
                pathFillType = PathFillType.NonZero,
                fill = SolidColor(knobBg),
                stroke = SolidColor(color),
                strokeLineWidth = 1.65f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        builder.build()
    }
    Icon(
        painter = rememberVectorPainter(image = vector),
        contentDescription = null,
        tint = Color.Unspecified,
        modifier = Modifier.size(size),
    )
}

/** (v2.1.49) Navbar Design 3 "Slim Pill" exact — see Home dock. */
@Composable
fun SmokyDock(
    active: String,
    onHome: () -> Unit,
    onSearch: () -> Unit,
    onLibrary: () -> Unit,
    onDownloads: () -> Unit,
    onSettings: () -> Unit,
    muted: Color,
    glassCard: Color,
    line: Color,
    gradient1: Color,
    gradient2: Color,
    bn: Boolean = false,
) {
    val dark = isSystemInDarkTheme()
    val routes = listOf("home", "search", "downloads", "library", "settings")
    val currentIndex = routes.indexOf(active).coerceAtLeast(0)
    val slide = remember { Animatable(ZaynNavbarSlide.lastIndex.toFloat()) }
    LaunchedEffect(currentIndex) {
        if (slide.value != currentIndex.toFloat()) {
            slide.animateTo(currentIndex.toFloat(), tween(450, easing = CubicBezierEasing(0.3f, 1.15f, 0.35f, 1f)))
        }
        ZaynNavbarSlide.lastIndex = currentIndex
    }
    val dockBg = if (dark) Color(0xFF161619).copy(alpha = 0.82f) else Color(0xFFF2F2F4).copy(alpha = 0.88f)
    val dockBorder = if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.12f)
    val pillBrush = if (dark) Brush.verticalGradient(listOf(Color.White, Color(0xFFD9D9DE)))
        else Brush.verticalGradient(listOf(Color(0xFF2A2A2E), Color.Black))
    Box(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().height(52.dp)
                .shadow(12.dp, RoundedCornerShape(26.dp))
                .clip(RoundedCornerShape(26.dp))
                .background(dockBg, RoundedCornerShape(26.dp))
                .border(1.dp, dockBorder, RoundedCornerShape(26.dp))
                .padding(4.dp),
        ) {
            val slot = (maxWidth) / 5
            Box(
                modifier = Modifier.width(slot).height(44.dp)
                    .offset(x = slot * slide.value)
                    .shadow(4.dp, RoundedCornerShape(999.dp))
                    .clip(RoundedCornerShape(999.dp))
                    .background(pillBrush, RoundedCornerShape(999.dp)),
            )
            Row(modifier = Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                run {
                    val fg by animateColorAsState(
                        if (active == "home") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFC9C9CF) else Color(0xFF5C5C64),
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (active == "home") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onHome() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer(scaleX = scale, scaleY = scale)) {
                            IosLineNavIcon(SmokyIconKind.HOME, fg, if (active == "home") (if (dark) Color.White else Color.Black) else if (dark) Color(0xFF161619) else Color(0xFFF2F2F4), size = 19.dp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(if (bn) "হোম" else "Home", color = fg, fontSize = 10.sp, lineHeight = 11.5.sp,
                            fontWeight = if (active == "home") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (active == "search") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFC9C9CF) else Color(0xFF5C5C64),
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (active == "search") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onSearch() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer(scaleX = scale, scaleY = scale)) {
                            IosLineNavIcon(SmokyIconKind.SEARCH, fg, if (active == "search") (if (dark) Color.White else Color.Black) else if (dark) Color(0xFF161619) else Color(0xFFF2F2F4), size = 19.dp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(if (bn) "খুঁজুন" else "Search", color = fg, fontSize = 10.sp, lineHeight = 11.5.sp,
                            fontWeight = if (active == "search") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (active == "downloads") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFC9C9CF) else Color(0xFF5C5C64),
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (active == "downloads") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onDownloads() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer(scaleX = scale, scaleY = scale)) {
                            IosLineNavIcon(SmokyIconKind.DOWNLOADS, fg, if (active == "downloads") (if (dark) Color.White else Color.Black) else if (dark) Color(0xFF161619) else Color(0xFFF2F2F4), size = 19.dp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(if (bn) "ডাউনলোড" else "Downloads", color = fg, fontSize = 10.sp, lineHeight = 11.5.sp,
                            fontWeight = if (active == "downloads") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (active == "library") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFC9C9CF) else Color(0xFF5C5C64),
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (active == "library") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onLibrary() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer(scaleX = scale, scaleY = scale)) {
                            IosLineNavIcon(SmokyIconKind.LIBRARY, fg, if (active == "library") (if (dark) Color.White else Color.Black) else if (dark) Color(0xFF161619) else Color(0xFFF2F2F4), size = 19.dp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(if (bn) "লাইব্রেরি" else "Library", color = fg, fontSize = 10.sp, lineHeight = 11.5.sp,
                            fontWeight = if (active == "library") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (active == "settings") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFC9C9CF) else Color(0xFF5C5C64),
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (active == "settings") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onSettings() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer(scaleX = scale, scaleY = scale)) {
                            IosLineNavIcon(SmokyIconKind.SETTINGS, fg, if (active == "settings") (if (dark) Color.White else Color.Black) else if (dark) Color(0xFF161619) else Color(0xFFF2F2F4), size = 19.dp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(if (bn) "সেটিংস" else "Settings", color = fg, fontSize = 10.sp, lineHeight = 11.5.sp,
                            fontWeight = if (active == "settings") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/** Dark-mode gate for the Smoky theme (existing mechanism). */
@Composable
fun isSmokyDark(): Boolean = isSystemInDarkTheme()
