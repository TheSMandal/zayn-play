package app.netlify.zaynplay.ui.browse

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
    Canvas(modifier = modifier.fillMaxSize()) {
        val glow1 = app.netlify.zaynplay.ui.home.GlassThemes.current.bg1
        val glow2 = app.netlify.zaynplay.ui.home.GlassThemes.current.bg3
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(glow1.copy(alpha = 0.85f), Color.Transparent),
                center = Offset(size.width * 0.85f, -60f),
                radius = size.width * 0.95f,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(glow2.copy(alpha = 0.8f), Color.Transparent),
                center = Offset(-80f, size.height * 0.55f),
                radius = size.width * 0.9f,
            ),
        )
    }
}

/** One glass container (preview rows card: radius 16px, 1px line
 * border) for a Details section. Callers add their own outer
 * padding; inner padding is 16dp. */
@Composable
fun SmokyGlassCard(tokens: SmokyBrowseTokens, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(gradCardBrushForDark(isSystemInDarkTheme()), RoundedCornerShape(16.dp))
            .border(1.dp, tokens.line, RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) { content() }
}

/** Dark-mode gate for the Smoky theme (existing mechanism). */
@Composable
fun isSmokyBrowseDark(): Boolean = isSystemInDarkTheme()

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

private fun gradStops(dark: Boolean, kind: String): Array<Pair<Float, Color>> {
    // (TEST Liquid Glass) Stops from the chosen glass theme;
    // forceDark overlays in a Dim Light theme use Midnight Onyx.
    val t = if (dark && !app.netlify.zaynplay.ui.home.GlassThemes.current.dark) app.netlify.zaynplay.ui.home.GlassThemes.effective(true) else app.netlify.zaynplay.ui.home.GlassThemes.current
    return when (kind) {
        "bg" -> arrayOf(0f to t.bg1, 0.52f to t.bg2, 1f to t.bg3)
        "card" -> arrayOf(0f to t.card1, 0.58f to t.card2, 1f to t.card3)
        "chip" -> arrayOf(0f to t.chip1, 1f to t.chip2)
        "selected" -> arrayOf(0f to t.accent1, 1f to t.accent2)
        "heroWatch" -> arrayOf(0f to t.accent1, 1f to t.accent2)
        "nav" -> arrayOf(0f to t.card1.copy(alpha = 0.92f), 1f to t.card2.copy(alpha = 0.94f))
        "tile" -> arrayOf(0f to t.chip1, 0.6f to t.chip2, 1f to t.card3)
        "track" -> arrayOf(0f to t.chip1, 1f to t.chip2)
        else -> arrayOf(0f to Color.Transparent, 1f to Color.Transparent)
    }
}

// (v2.1.38 perf) Brushes are size-independent (Offset.Infinite):
// cache them instead of allocating a new gradient + stops array on
// every recomposition of every card/row (owner: slow loading).
private val gradBrushCache = java.util.concurrent.ConcurrentHashMap<String, Brush>()
private fun gradBrush(dark: Boolean, kind: String): Brush =
    gradBrushCache.getOrPut("$dark|$kind|${app.netlify.zaynplay.ui.home.GlassThemes.currentId}") {
        Brush.linearGradient(*gradStops(dark, kind), start = Offset.Zero, end = Offset.Infinite)
    }

fun gradBgBrush(pal: BrowsePalette, forceDark: Boolean = false): Brush = gradBrush(forceDark || pal.isDarkGrad, "bg")
fun gradCardBrush(pal: BrowsePalette, forceDark: Boolean = false): Brush = gradBrush(forceDark || pal.isDarkGrad, "card")
fun gradChipBrush(pal: BrowsePalette, forceDark: Boolean = false): Brush = gradBrush(forceDark || pal.isDarkGrad, "chip")
fun gradSelectedBrush(pal: BrowsePalette, forceDark: Boolean = false): Brush = gradBrush(forceDark || pal.isDarkGrad, "selected")
fun gradNavBrush(pal: BrowsePalette): Brush = gradBrush(pal.isDarkGrad, "nav")
fun gradTileBrush(pal: BrowsePalette): Brush = gradBrush(pal.isDarkGrad, "tile")
fun gradTrackBrush(pal: BrowsePalette): Brush = gradBrush(pal.isDarkGrad, "track")
fun gradCardBrushForDark(dark: Boolean): Brush = gradBrush(dark, "card")
fun gradTileBrushForDark(dark: Boolean): Brush = gradBrush(dark, "tile")
fun gradSelectedBrushForDark(dark: Boolean): Brush = gradBrush(dark, "selected")

/** Sheet/dialog surface: card gradient at 97% so text over posters
 * stays fully readable (same reason sheetBg existed). */
fun gradSheetBrush(pal: BrowsePalette, forceDark: Boolean = false): Brush {
    val stops = gradStops(forceDark || pal.isDarkGrad, "card")
        .map { it.first to it.second.copy(alpha = 0.97f) }.toTypedArray()
    return Brush.linearGradient(*stops, start = Offset.Zero, end = Offset.Infinite)
}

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

// ---- Exact Feather icons (preview SVGs, verbatim path data) ----
// Same approach as account-ui/SmokyNoir.kt: the preview's Feather
// stroke icons (24x24, stroke-width 2, round caps/joins) rendered
// from the SAME path data via PathParser. Circles are converted to
// two-arc paths.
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

enum class SmokyBrowseIconKind { HOME, SEARCH, LIBRARY, DOWNLOADS, SETTINGS }

private fun SmokyBrowseIconKind.pathData(): String = when (this) {
    SmokyBrowseIconKind.HOME -> FEATHER_HOME
    SmokyBrowseIconKind.SEARCH -> FEATHER_SEARCH
    SmokyBrowseIconKind.LIBRARY -> FEATHER_BOOKMARK
    SmokyBrowseIconKind.DOWNLOADS -> FEATHER_DOWNLOAD
    SmokyBrowseIconKind.SETTINGS -> FEATHER_SETTINGS
}

/** One Feather stroke icon, exact preview geometry. */
@Composable
fun SmokyBrowseIcon(kind: SmokyBrowseIconKind, color: Color, size: Dp = 21.dp, modifier: Modifier = Modifier) {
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

// ---- (v2.1.37) Navbar icon style No.14 "iOS Line" (owner pick
// 2026-12-16, preview zayn-play-20-navbar-icons) ----
// Outline only, no fill; 1.65 stroke on the 24 grid, round
// caps/joins, detail strokes 1.4025, ~21dp in the dock. Selected
// state is brightness only (see dock item) — no dot, underline,
// indicator pill or fill swap. Settings knob fill = pill bg so
// the slider line breaks behind each knob, as previewed.
private fun iosLineNavPaths(kind: SmokyBrowseIconKind): Triple<String, String, String?> = when (kind) {
    SmokyBrowseIconKind.HOME -> Triple(
        "M4.5 10.8 L12 4 L19.5 10.8 V18.5 a1.5 1.5 0 0 1-1.5 1.5 H6 a1.5 1.5 0 0 1-1.5-1.5 Z",
        "M9.8 20 V14.2 a2.2 2.2 0 0 1 4.4 0 V20",
        null,
    )
    SmokyBrowseIconKind.SEARCH -> Triple(
        "M4.4 10.8a6.4 6.4 0 1 0 12.8 0a6.4 6.4 0 1 0-12.8 0z M15.6 15.6 L20.5 20.5",
        "",
        null,
    )
    SmokyBrowseIconKind.DOWNLOADS -> Triple(
        "M3.4 12a8.6 8.6 0 1 0 17.2 0a8.6 8.6 0 1 0-17.2 0z",
        "M12 7.2 V15.2 M8.6 11.8 L12 15.4 L15.4 11.8",
        null,
    )
    SmokyBrowseIconKind.LIBRARY -> Triple(
        "M12 6.2 C10 4.6 7 4.2 4.2 4.8 V18.6 C7 18 10 18.4 12 20 C14 18.4 17 18 19.8 18.6 V4.8 C17 4.2 14 4.6 12 6.2 Z",
        "M12 6.2 V20",
        null,
    )
    SmokyBrowseIconKind.SETTINGS -> Triple(
        "M4.5 7 H19.5 M4.5 12 H19.5 M4.5 17 H19.5",
        "",
        "M12.7 7a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0-4.6 0z " +
            "M6.2 12a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0-4.6 0z " +
            "M14.2 17a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0-4.6 0z",
    )
    else -> Triple("", "", null)
}

@Composable
private fun IosLineNavIcon(kind: SmokyBrowseIconKind, color: Color, knobBg: Color, size: Dp = 21.dp) {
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
    val dark = isSystemInDarkTheme()
    val routes = listOf("home", "search", "downloads", "library", "settings")
    val currentIndex = routes.indexOf(current).coerceAtLeast(0)
    val slide = remember { Animatable(ZaynNavbarSlide.lastIndex.toFloat()) }
    LaunchedEffect(currentIndex) {
        if (slide.value != currentIndex.toFloat()) {
            slide.animateTo(currentIndex.toFloat(), tween(450, easing = CubicBezierEasing(0.3f, 1.15f, 0.35f, 1f)))
        }
        ZaynNavbarSlide.lastIndex = currentIndex
    }
    val dockBg = app.netlify.zaynplay.ui.home.GlassThemes.current.card2.copy(alpha = 0.85f)
    val dockBorder = app.netlify.zaynplay.ui.home.GlassThemes.current.line
    val pillBrush = Brush.verticalGradient(listOf(app.netlify.zaynplay.ui.home.GlassThemes.current.accent1, app.netlify.zaynplay.ui.home.GlassThemes.current.accent2))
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
                        if (current == "home") app.netlify.zaynplay.ui.home.GlassThemes.current.onAccent
                        else app.netlify.zaynplay.ui.home.GlassThemes.current.muted,
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (current == "home") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onHome() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer(scaleX = scale, scaleY = scale)) {
                            IosLineNavIcon(SmokyBrowseIconKind.HOME, fg, if (current == "home") (if (dark) Color.White else Color.Black) else if (dark) Color(0xFF161619) else Color(0xFFF2F2F4), size = 19.dp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text("Home", color = fg, fontSize = 10.sp, lineHeight = 11.5.sp,
                            fontWeight = if (current == "home") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (current == "search") app.netlify.zaynplay.ui.home.GlassThemes.current.onAccent
                        else app.netlify.zaynplay.ui.home.GlassThemes.current.muted,
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (current == "search") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onSearch() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer(scaleX = scale, scaleY = scale)) {
                            IosLineNavIcon(SmokyBrowseIconKind.SEARCH, fg, if (current == "search") (if (dark) Color.White else Color.Black) else if (dark) Color(0xFF161619) else Color(0xFFF2F2F4), size = 19.dp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text("Search", color = fg, fontSize = 10.sp, lineHeight = 11.5.sp,
                            fontWeight = if (current == "search") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (current == "downloads") app.netlify.zaynplay.ui.home.GlassThemes.current.onAccent
                        else app.netlify.zaynplay.ui.home.GlassThemes.current.muted,
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (current == "downloads") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onDownloads() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer(scaleX = scale, scaleY = scale)) {
                            IosLineNavIcon(SmokyBrowseIconKind.DOWNLOADS, fg, if (current == "downloads") (if (dark) Color.White else Color.Black) else if (dark) Color(0xFF161619) else Color(0xFFF2F2F4), size = 19.dp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text("Downloads", color = fg, fontSize = 10.sp, lineHeight = 11.5.sp,
                            fontWeight = if (current == "downloads") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (current == "library") app.netlify.zaynplay.ui.home.GlassThemes.current.onAccent
                        else app.netlify.zaynplay.ui.home.GlassThemes.current.muted,
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (current == "library") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onLibrary() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer(scaleX = scale, scaleY = scale)) {
                            IosLineNavIcon(SmokyBrowseIconKind.LIBRARY, fg, if (current == "library") (if (dark) Color.White else Color.Black) else if (dark) Color(0xFF161619) else Color(0xFFF2F2F4), size = 19.dp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text("Library", color = fg, fontSize = 10.sp, lineHeight = 11.5.sp,
                            fontWeight = if (current == "library") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (current == "settings") app.netlify.zaynplay.ui.home.GlassThemes.current.onAccent
                        else app.netlify.zaynplay.ui.home.GlassThemes.current.muted,
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (current == "settings") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onSettings() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer(scaleX = scale, scaleY = scale)) {
                            IosLineNavIcon(SmokyBrowseIconKind.SETTINGS, fg, if (current == "settings") (if (dark) Color.White else Color.Black) else if (dark) Color(0xFF161619) else Color(0xFFF2F2F4), size = 19.dp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text("Settings", color = fg, fontSize = 10.sp, lineHeight = 11.5.sp,
                            fontWeight = if (current == "settings") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}
