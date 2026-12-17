package app.netlify.zaynplay.ui.browse

import app.netlify.zaynplay.ui.home.GlassThemes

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
import app.netlify.zaynplay.ui.home.GlassIcon
import app.netlify.zaynplay.ui.home.GlassIconKind
import app.netlify.zaynplay.ui.home.LiquidGlassTabBar
import app.netlify.zaynplay.ui.home.glassBrush
import app.netlify.zaynplay.ui.home.glassSheetBrush
import app.netlify.zaynplay.ui.home.glassSurface
import app.netlify.zaynplay.ui.home.ZaynNavbarSlide
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * (v2.1.22) SMOKY NOIR — the full-layout preview
 * (cloud/preview-smoky-noir-full-layout.html, 8 phones), applied to
 * the Browse screens in Kotlin/Compose. This file replaces
 * DetailsFrosted.kt (v2.1.21) ENTIRELY: no Frosted Glass token may
 * appear in this build — see the theme grep proof in REPORT.md
 * (Smoky hex present, Frosted hex zero).
 *
 * Tokens are the preview's EXACT dark values, verbatim (same values
 * as account-ui/SmokyNoir.kt):
 *  mesh --bg: radial-gradient(320px 220px at 20% 5%, #7c2d12, transparent 70%),
 *    radial-gradient(300px 200px at 85% 30%, #451a03, transparent 70%),
 *    radial-gradient(280px 220px at 50% 95%, #1c0a00, transparent 70%), base #0a0a0f
 *  card glass rgba(255,255,255,.06); ink #f5f5f4; muted #b8b8c4
 *  accents #fb923c / #f59e0b; line rgba(255,255,255,.14)
 *  active nav pill / Play gradient: linear-gradient(90deg, #ff2d20, #ff7a18)
 *  type badge gradient: linear-gradient(90deg, #ff2d20, #ff3b30)
 *  solid red #e8261c; star gold #fbbf24; provider tile sky #0ea5e9
 *  cast initials: native glass tile (the preview's per-person mock
 *  gradients carry no rule for which person gets which colour —
 *  see REPORT.md, NOT REPRODUCIBLE).
 *
 * DARK ONLY: the preview is dark-only. No light Smoky tokens are
 * invented — in light mode the screens keep their existing v2.1.21
 * standard light palettes (isSystemInDarkTheme(), the app's existing
 * mechanism). NOT REPRODUCIBLE (see REPORT.md): CSS
 * backdrop-filter: blur(16px) and CSS box-shadows — Compose has
 * neither; the glass fills use the preview's exact rgba values and
 * no shadow is drawn.
 */
data class SmokyBrowseTokens(
    val meshBase: Color,
    val blobEmber: Color,
    val blobDeep: Color,
    val blobDark: Color,
    val ink: Color,
    val muted: Color,
    val desc: Color,
    val glassCard: Color,
    val line: Color,
    val lineStrong: Color,
    val line20: Color,
    val amber: Color,
    val amber2: Color,
    val redOrange1: Color,
    val redOrange2: Color,
    val badgeRed2: Color,
    val solidRed: Color,
    val star: Color,
    val providerBlue: Color,
)

/** The preview's exact dark Smoky tokens. Call only in dark mode. */
fun smokyBrowseTokens(): SmokyBrowseTokens {
    val t = app.netlify.zaynplay.ui.home.GlassThemes.current
    return SmokyBrowseTokens(
        meshBase = t.bg2, blobEmber = t.bg1, blobDeep = t.bg3,
        blobDark = t.bg2, ink = t.ink, muted = t.muted, desc = t.muted,
        glassCard = t.card2, line = t.line,
        lineStrong = t.line, line20 = t.line,
        amber = t.accent1, amber2 = t.accent2,
        redOrange1 = t.accent1, redOrange2 = t.accent2,
        badgeRed2 = t.accent2, solidRed = t.accent2, star = t.accent1,
        providerBlue = t.chip1,
    )
}

/** The Smoky colours as a BrowsePalette (dark mode only). bg is
 * Transparent: the mesh is drawn behind the screen. */
fun smokyBrowsePalette(tokens: SmokyBrowseTokens): BrowsePalette = glassBrowsePalette()

/** (Gradient Look) Preview screen background highlights: radial
 * glow top-right + bottom-left over the root gradBgBrush gradient
 * (Dark #1b1b1f->#060607->#111114 / Light inverse), both modes. */
@Composable
fun SmokyBrowseMeshBackground(dark: Boolean, modifier: Modifier = Modifier) {
    // (TEST Liquid Glass v6 fidelity) Same preview wallpaper as
    // Home (saturated radial glows over the theme base) — the old
    // two-glow transparent mesh left Browse screens washed out
    // next to Home. Signature kept for call sites.
    app.netlify.zaynplay.ui.home.GlassWallpaper(modifier)
}

/** One glass container (preview rows card: radius 16px, 1px line
 * border) for a Details section. Callers add their own outer
 * padding; inner padding is 16dp. */
@Composable
fun SmokyGlassCard(tokens: SmokyBrowseTokens, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    // (TEST Liquid Glass v6 fidelity) Grouped-glass container:
    // near-opaque glass material, radius26, specular rim — was a
    // radius16 translucent card with a plain hairline border.
    Box(
        modifier = modifier
            .fillMaxWidth()
            .glassSurface(RoundedCornerShape(26.dp), elevation = 14.dp)
            .padding(16.dp),
    ) { content() }
}

/** Dark-mode gate for the Smoky theme (existing mechanism). */
@Composable
fun isSmokyBrowseDark(): Boolean = GlassThemes.current.dark

// ---- Gradient Look (owner preview zayn-play-gradient-look-preview,
// 2026-12-16): every surface is a soft B&W gradient, Dark and Light
// inverse. Tokens verbatim from the preview CSS variables:
//  Dark  bg #1b1b1f->#060607->#111114, card #2e2e34->#19191d->#232329,
//        chip #26262c->#151518, selected #ffffff->#dedee4->#a9a9b3
//        (black text), nav rgba(52,52,60,.92)->rgba(18,18,21,.94),
//        heading text #ffffff->#d9d9de->#8f8f98
//  Light bg #ffffff->#ececf0->#f7f7fa, card #ffffff->#ededf1->#f7f7fa,
//        chip #ffffff->#e7e7ec, selected #3a3a41->#141417->#000000
//        (white text), nav rgba(255,255,255,.94)->rgba(225,225,231,.95),
//        heading text #050506->#2c2c31->#76767f
// Dark is read from the palette ink (white ink = Dark palette), so
// every existing call site keeps working unchanged. forceDark is for
// the fixed-dark long-press overlay, dark in both modes.
val BrowsePalette.isDarkGrad: Boolean get() = ink.red > 0.5f

// (TEST Liquid Glass v6 fidelity) Browse brushes now resolve to
// the SAME near-opaque glass material as Home. Before, card/chip/
// tile/track were the translucent theme alphas (white .20/.08),
// selected was the accent gradient and sheet was .97 of a
// translucent colour — Browse/Downloads surfaces were washed out
// and unreadable over posters next to Home. Selected = solid ink
// (preview .pchip.on / .primarybtn), sheet = sheet glass.
fun gradBgBrush(pal: BrowsePalette, forceDark: Boolean = false): Brush =
    Brush.verticalGradient(
        listOf(
            app.netlify.zaynplay.ui.home.GlassThemes.effective(forceDark).bg1,
            app.netlify.zaynplay.ui.home.GlassThemes.effective(forceDark).bg2,
        ),
    )
fun gradCardBrush(pal: BrowsePalette, forceDark: Boolean = false): Brush = glassBrush(forceDark)
fun gradChipBrush(pal: BrowsePalette, forceDark: Boolean = false): Brush = glassBrush(forceDark)
fun gradSelectedBrush(pal: BrowsePalette, forceDark: Boolean = false): Brush =
    SolidColor(app.netlify.zaynplay.ui.home.GlassThemes.effective(forceDark).ink)
fun gradNavBrush(pal: BrowsePalette): Brush = glassBrush()
fun gradTileBrush(pal: BrowsePalette): Brush = glassBrush()
fun gradTrackBrush(pal: BrowsePalette): Brush = glassBrush()
fun gradCardBrushForDark(dark: Boolean): Brush = glassBrush(forceDark = dark)
fun gradTileBrushForDark(dark: Boolean): Brush = glassBrush(forceDark = dark)
fun gradSelectedBrushForDark(dark: Boolean): Brush =
    SolidColor(app.netlify.zaynplay.ui.home.GlassThemes.effective(dark).ink)

/** Sheet/dialog surface: preview sheet glass (near-opaque). */
fun gradSheetBrush(pal: BrowsePalette, forceDark: Boolean = false): Brush =
    glassSheetBrush(forceDark)

/** Profile-avatar conic ring (preview .ava), Dark/Light inverse. */
fun gradAvatarRingBrush(pal: BrowsePalette): Brush = Brush.sweepGradient(
    with(app.netlify.zaynplay.ui.home.GlassThemes.current) { listOf(accent1, accent2, card2, accent1, accent2) },
)

/** Heading text gradient (preview .gt): white->#d9d9de->#8f8f98 in
 * Dark, black->grey in Light. Headings only — body/card text stays
 * solid ink for contrast. */
fun gradHeadingStyle(
    pal: BrowsePalette,
    size: TextUnit,
    weight: FontWeight,
    forceDark: Boolean = false,
): TextStyle = TextStyle(
    brush = Brush.verticalGradient(
        0f to app.netlify.zaynplay.ui.home.GlassThemes.effective(forceDark).ink, 1f to app.netlify.zaynplay.ui.home.GlassThemes.effective(forceDark).muted,
    ),
    fontSize = size,
    fontWeight = weight,
)

/** Muted companion gradient (preview .gm) for the PLAY wordmark half. */
fun gradMutedStyle(pal: BrowsePalette, size: TextUnit, weight: FontWeight): TextStyle = TextStyle(
    brush = Brush.verticalGradient(
        listOf(app.netlify.zaynplay.ui.home.GlassThemes.current.muted, app.netlify.zaynplay.ui.home.GlassThemes.current.faint),
    ),
    fontSize = size,
    fontWeight = weight,
)

// ---- (TEST Liquid Glass v6 fidelity) SF-like bold icons ----
// Same delegation as Home: GlassIcon (2.15 rounded strokes,
// filled selected silhouette) replaces the thin Feather strokes.
// Call sites/signatures unchanged.
enum class SmokyBrowseIconKind { HOME, SEARCH, LIBRARY, DOWNLOADS, SETTINGS }

private fun SmokyBrowseIconKind.glassKind(): GlassIconKind = when (this) {
    SmokyBrowseIconKind.HOME -> GlassIconKind.HOME
    SmokyBrowseIconKind.SEARCH -> GlassIconKind.SEARCH
    SmokyBrowseIconKind.LIBRARY -> GlassIconKind.BOOK
    SmokyBrowseIconKind.DOWNLOADS -> GlassIconKind.DOWNLOAD
    SmokyBrowseIconKind.SETTINGS -> GlassIconKind.SLIDERS
}

@Composable
fun SmokyBrowseIcon(kind: SmokyBrowseIconKind, color: Color, size: Dp = 21.dp, modifier: Modifier = Modifier) {
    GlassIcon(kind.glassKind(), color, size = size, modifier = modifier)
}

@Composable
private fun IosLineNavIcon(
    kind: SmokyBrowseIconKind,
    color: Color,
    knobBg: Color,
    size: Dp = 21.dp,
    selected: Boolean = false,
) {
    GlassIcon(kind.glassKind(), color, size = size, filled = selected)
}

/** (TEST Liquid Glass v6) Floating glass tab bar (68dp, sliding
 * bubble) — replaces the Slim Pill internals; signature, routes,
 * labels and callbacks unchanged. */
@Composable
fun SmokyBrowseDock(
    pal: BrowsePalette,
    tokens: SmokyBrowseTokens?,
    current: String,
    onHome: () -> Unit,
    onSearch: () -> Unit,
    onLibrary: () -> Unit,
    onDownloads: () -> Unit,
    onSettings: () -> Unit,
) {
    val routes = listOf("home", "search", "downloads", "library", "settings")
    val kinds = listOf(
        SmokyBrowseIconKind.HOME, SmokyBrowseIconKind.SEARCH,
        SmokyBrowseIconKind.DOWNLOADS, SmokyBrowseIconKind.LIBRARY,
        SmokyBrowseIconKind.SETTINGS,
    )
    val actions = listOf(onHome, onSearch, onDownloads, onLibrary, onSettings)
    LiquidGlassTabBar(
        selectedIndex = routes.indexOf(current).coerceAtLeast(0),
        labels = listOf("Home", "Search", "Downloads", "Library", "Settings"),
        onSelect = { i -> actions[i]() },
    ) { i, fg, selected ->
        IosLineNavIcon(kinds[i], fg, knobBg = Color.Transparent, size = 23.dp, selected = selected)
    }
}
