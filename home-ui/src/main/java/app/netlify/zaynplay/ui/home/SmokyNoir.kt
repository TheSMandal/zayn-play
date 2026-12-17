package app.netlify.zaynplay.ui.home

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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
 * (cloud/preview-smoky-noir-full-layout.html, phone 1 Home /
 * cloud/home-designs-20-glass.html design #3 'Smoky Noir'), applied
 * to Home in Kotlin/Compose.
 *
 * Tokens are the preview's EXACT dark values, verbatim (same values
 * as account-ui/SmokyNoir.kt and browse-ui/SmokyNoir.kt):
 *  mesh --bg: radial-gradient(320px 220px at 20% 5%, #7c2d12, transparent 70%),
 *    radial-gradient(300px 200px at 85% 30%, #451a03, transparent 70%),
 *    radial-gradient(280px 220px at 50% 95%, #1c0a00, transparent 70%), base #0a0a0f
 *  card glass rgba(255,255,255,.06); ink #f5f5f4; muted #b8b8c4
 *  accents #fb923c / #f59e0b; line rgba(255,255,255,.14)
 *  active tab / Watch Now / dock pill gradient: #ff2d20 -> #ff7a18
 *  avatar gradient #ff8a3d -> #e8261c; tag pill solid red #e8261c
 *
 * DARK ONLY: the preview is dark-only. No light Smoky tokens are
 * invented — in light mode Home keeps its existing v2.1.21 standard
 * light palette. NOT REPRODUCIBLE (see REPORT.md): CSS
 * backdrop-filter: blur(16px) and CSS box-shadows — Compose has
 * neither; the glass fills use the preview's exact rgba values and
 * no shadow is drawn. The preview's 2-col poster GRID is not
 * reproduced either: native Home is horizontal LazyRow rails with
 * dynamic sections, and converting to a grid would delete rail
 * scrolling + dynamic sections.
 */
data class SmokyHomeTokens(
    val meshBase: Color,
    val blobEmber: Color,
    val blobDeep: Color,
    val blobDark: Color,
    val ink: Color,
    val muted: Color,
    val glassCard: Color,
    val line: Color,
    val amber: Color,
    val redOrange1: Color,
    val redOrange2: Color,
    val avatarFrom: Color,
    val avatarTo: Color,
)

/** The preview's exact dark Smoky tokens. Call only in dark mode. */
fun smokyHomeTokens(): SmokyHomeTokens {
    val t = GlassThemes.current
    return SmokyHomeTokens(
        meshBase = t.bg2, blobEmber = t.bg1, blobDeep = t.bg3,
        blobDark = t.bg2, ink = t.ink, muted = t.muted,
        glassCard = t.card2, line = t.line,
        amber = t.accent1, redOrange1 = t.accent1, redOrange2 = t.accent2,
        avatarFrom = t.chip1, avatarTo = t.chip2,
    )
}

/** (Gradient Look) Preview screen background highlights: radial
 * glow top-right + bottom-left over the root gradBgBrush gradient
 * (Dark #1b1b1f->#060607->#111114 / Light inverse), both modes. */
@Composable
fun SmokyHomeMeshBackground(dark: Boolean, modifier: Modifier = Modifier) {
    // (TEST Liquid Glass v6) The preview wallpaper (saturated
    // radial glows over the theme base) replaces the old mesh;
    // glass surfaces float over it. Signature kept for call sites.
    GlassWallpaper(modifier)
}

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
val HomePalette.isDarkGrad: Boolean get() = ink.red > 0.5f

// (TEST Liquid Glass v6) Every legacy grad* surface now resolves
// to the preview glass material so call sites that are not
// individually redesigned still render as glass: card/chip/nav/
// tile/track = glassBrush, selected = solid ink (preview
// .pchip.on / .primarybtn, text = onInk), heroWatch = dark glass
// over the poster, bg = wallpaper base, sheet = sheet glass.
fun gradBgBrush(pal: HomePalette, forceDark: Boolean = false): Brush =
    Brush.verticalGradient(
        listOf(
            GlassThemes.effective(forceDark).bg1,
            GlassThemes.effective(forceDark).bg2,
        ),
    )
fun gradCardBrush(pal: HomePalette, forceDark: Boolean = false): Brush = glassBrush(forceDark)
fun gradChipBrush(pal: HomePalette, forceDark: Boolean = false): Brush = glassBrush(forceDark)
fun gradSelectedBrush(pal: HomePalette, forceDark: Boolean = false): Brush =
    SolidColor(GlassThemes.effective(forceDark).ink)
fun gradHeroWatchBrush(pal: HomePalette): Brush = glassBrush(forceDark = true)
fun gradNavBrush(pal: HomePalette): Brush = glassBrush()
fun gradTileBrush(pal: HomePalette): Brush = glassBrush()
fun gradTrackBrush(pal: HomePalette): Brush = glassBrush()
fun gradCardBrushForDark(dark: Boolean): Brush = glassBrush(forceDark = dark)

/** Sheet/dialog surface: preview sheet glass (near-opaque). */
fun gradSheetBrush(pal: HomePalette, forceDark: Boolean = false): Brush =
    glassSheetBrush(forceDark)

fun gradAvatarRingBrush(pal: HomePalette): Brush = Brush.sweepGradient(
    with(GlassThemes.current) { listOf(accent1, accent2, card2, accent1, accent2) },
)

/** Heading text gradient (preview .gt): white->#d9d9de->#8f8f98 in
 * Dark, black->grey in Light. Headings only — body/card text stays
 * solid ink for contrast. */
fun gradHeadingStyle(
    pal: HomePalette,
    size: TextUnit,
    weight: FontWeight,
    forceDark: Boolean = false,
): TextStyle = TextStyle(
    color = GlassThemes.effective(forceDark).ink,
    fontSize = size,
    fontWeight = weight,
    letterSpacing = (-0.3).sp,
)

/** Muted companion style for secondary wordmark/heading text. */
fun gradMutedStyle(pal: HomePalette, size: TextUnit, weight: FontWeight): TextStyle = TextStyle(
    color = GlassThemes.current.muted,
    fontSize = size,
    fontWeight = weight,
    letterSpacing = (-0.3).sp,
)

// ---- (TEST Liquid Glass v6 fidelity) SF-like bold icons ----
// The thin Feather strokes (1.65/1.8) read as web icons beside
// the preview; both entry points now delegate to GlassIcon
// (LiquidGlass.kt): 2.15 rounded strokes, filled silhouette for
// the tab bar's selected tab. Call sites/signatures unchanged.
enum class SmokyHomeIconKind { HOME, SEARCH, LIBRARY, DOWNLOADS, SETTINGS }

private fun SmokyHomeIconKind.glassKind(): GlassIconKind = when (this) {
    SmokyHomeIconKind.HOME -> GlassIconKind.HOME
    SmokyHomeIconKind.SEARCH -> GlassIconKind.SEARCH
    SmokyHomeIconKind.LIBRARY -> GlassIconKind.BOOK
    SmokyHomeIconKind.DOWNLOADS -> GlassIconKind.DOWNLOAD
    SmokyHomeIconKind.SETTINGS -> GlassIconKind.SLIDERS
}

@Composable
fun SmokyHomeIcon(kind: SmokyHomeIconKind, color: Color, size: Dp = 21.dp, modifier: Modifier = Modifier) {
    GlassIcon(kind.glassKind(), color, size = size, modifier = modifier)
}

@Composable
private fun IosLineNavIcon(
    kind: SmokyHomeIconKind,
    color: Color,
    knobBg: Color,
    size: Dp = 21.dp,
    selected: Boolean = false,
) {
    GlassIcon(kind.glassKind(), color, size = size, filled = selected)
}

/** Shared across Home/Browse/Account docks (all depend on
 * :home-ui) so the white pill SLIDES from the previous tab to the
 * new one when the screen changes, instead of jumping. */
object ZaynNavbarSlide { var lastIndex: Int = 0 }

/** (TEST Liquid Glass v6) Floating glass tab bar (68dp, sliding
 * bubble) — replaces the Slim Pill internals; routes, labels,
 * callbacks and the cross-screen slide are unchanged. */
@Composable
fun SmokyHomeDock(pal: HomePalette, viewModel: HomeViewModel) {
    val routes = listOf("home", "search", "downloads", "library", "settings")
    val kinds = listOf(
        SmokyHomeIconKind.HOME, SmokyHomeIconKind.SEARCH,
        SmokyHomeIconKind.DOWNLOADS, SmokyHomeIconKind.LIBRARY,
        SmokyHomeIconKind.SETTINGS,
    )
    LiquidGlassTabBar(
        selectedIndex = 0,
        labels = listOf("Home", "Search", "Downloads", "Library", "Settings"),
        onSelect = { i -> if (routes[i] != "home") viewModel.openDock(routes[i]) },
    ) { i, fg, selected ->
        IosLineNavIcon(kinds[i], fg, knobBg = Color.Transparent, size = 23.dp, selected = selected)
    }
}
