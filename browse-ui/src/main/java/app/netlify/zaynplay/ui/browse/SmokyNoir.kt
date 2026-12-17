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
fun smokyBrowseTokens(): SmokyBrowseTokens = SmokyBrowseTokens(
    meshBase = Color(0xFF060607),
    blobEmber = Color(0xFF1B1B1F),
    blobDeep = Color(0xFF111114),
    blobDark = Color(0xFF060607),
    ink = Color(0xFFFFFFFF),
    muted = Color(0xFFC9C9CF),
    desc = Color(0xFFD9D9DE),
    glassCard = Color(0xFF232329),
    line = Color(0xFF34343B),
    lineStrong = Color.White.copy(alpha = 0.16f),
    line20 = Color.White.copy(alpha = 0.20f),
    amber = Color(0xFFFFFFFF),
    amber2 = Color(0xFFFFFFFF),
    redOrange1 = Color(0xFFFFFFFF),
    redOrange2 = Color(0xFFFFFFFF),
    badgeRed2 = Color(0xFFFFFFFF),
    solidRed = Color(0xFFFFFFFF),
    star = Color(0xFFFFFFFF),
    providerBlue = Color(0xFF26262C),
)

/** The Smoky colours as a BrowsePalette (dark mode only). bg is
 * Transparent: the mesh is drawn behind the screen. */
fun smokyBrowsePalette(tokens: SmokyBrowseTokens): BrowsePalette =
    BrowsePalette(
        bg = Color(0xFF060607),
        panel = tokens.glassCard,
        panel2 = Color(0xFF26262C),
        line = tokens.line,
        ink = tokens.ink,
        ink2 = tokens.muted,
        cardBorder = tokens.line,
        // (v2.1.23 Fix 7) Home's dark value (White .18), NOT
        // tokens.lineStrong (.16) — the pill must match Home's
        // SearchButton border exactly.
        lineStrong = Color(0xFF3A3A41),
        gradient1 = tokens.redOrange1,
        gradient2 = Color(0xFFA9A9B3),
        onGradient = Color(0xFF0A0A0B),
    )

/** (Gradient Look) Preview screen background highlights: radial
 * glow top-right + bottom-left over the root gradBgBrush gradient
 * (Dark #1b1b1f->#060607->#111114 / Light inverse), both modes. */
@Composable
fun SmokyBrowseMeshBackground(dark: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val glow1 = if (dark) Color(0xFF1B1B1F) else Color.White
        val glow2 = if (dark) Color(0xFF111114) else Color(0xFFF7F7FA)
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
    val c = { hex: Long -> Color(hex) }
    return when (kind) {
        "bg" -> if (dark) arrayOf(0f to c(0xFF1B1B1F), 0.52f to c(0xFF060607), 1f to c(0xFF111114))
            else arrayOf(0f to c(0xFFFFFFFF), 0.52f to c(0xFFECECF0), 1f to c(0xFFF7F7FA))
        "card" -> if (dark) arrayOf(0f to c(0xFF2E2E34), 0.58f to c(0xFF19191D), 1f to c(0xFF232329))
            else arrayOf(0f to c(0xFFFFFFFF), 0.58f to c(0xFFEDEDF1), 1f to c(0xFFF7F7FA))
        "chip" -> if (dark) arrayOf(0f to c(0xFF26262C), 1f to c(0xFF151518))
            else arrayOf(0f to c(0xFFFFFFFF), 1f to c(0xFFE7E7EC))
        "selected" -> if (dark) arrayOf(0f to c(0xFFFFFFFF), 0.55f to c(0xFFDEDEE4), 1f to c(0xFFA9A9B3))
            else arrayOf(0f to c(0xFF3A3A41), 0.55f to c(0xFF141417), 1f to c(0xFF000000))
        "nav" -> if (dark) arrayOf(0f to Color(0xFF34343C).copy(alpha = 0.92f), 1f to Color(0xFF121215).copy(alpha = 0.94f))
            else arrayOf(0f to Color.White.copy(alpha = 0.94f), 1f to Color(0xFFE1E1E7).copy(alpha = 0.95f))
        "tile" -> if (dark) arrayOf(0f to c(0xFF38383F), 0.6f to c(0xFF19191D), 1f to c(0xFF2A2A31))
            else arrayOf(0f to c(0xFF3D3D45), 0.55f to c(0xFF151518), 1f to c(0xFF000000))
        "track" -> if (dark) arrayOf(0f to c(0xFF3A3A41), 1f to c(0xFF1D1D21))
            else arrayOf(0f to c(0xFFD7D7DE), 1f to c(0xFFECECF0))
        else -> arrayOf(0f to Color.Transparent, 1f to Color.Transparent)
    }
}

// (v2.1.38 perf) Brushes are size-independent (Offset.Infinite):
// cache them instead of allocating a new gradient + stops array on
// every recomposition of every card/row (owner: slow loading).
private val gradBrushCache = java.util.concurrent.ConcurrentHashMap<String, Brush>()
private fun gradBrush(dark: Boolean, kind: String): Brush =
    gradBrushCache.getOrPut("$dark|$kind") {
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
    if (pal.isDarkGrad) listOf(
        Color.White, Color(0xFF8A8A93), Color(0xFF2C2C31), Color(0xFFD9D9DE), Color.White,
    ) else listOf(
        Color(0xFF101013), Color(0xFF8A8A93), Color(0xFFE3E3E8), Color(0xFF3A3A41), Color(0xFF101013),
    ),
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
        *(if (forceDark || pal.isDarkGrad) arrayOf(
            0f to Color.White, 0.55f to Color(0xFFD9D9DE), 1f to Color(0xFF8F8F98),
        ) else arrayOf(
            0f to Color(0xFF050506), 0.55f to Color(0xFF2C2C31), 1f to Color(0xFF76767F),
        )),
    ),
    fontSize = size,
    fontWeight = weight,
)

/** Muted companion gradient (preview .gm) for the PLAY wordmark half. */
fun gradMutedStyle(pal: BrowsePalette, size: TextUnit, weight: FontWeight): TextStyle = TextStyle(
    brush = Brush.verticalGradient(
        if (pal.isDarkGrad) listOf(Color(0xFFC9C9CF), Color(0xFF8A8A92))
        else listOf(Color(0xFF4A4A52), Color(0xFF8A8A93)),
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
                        if (current == "home") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFC9C9CF) else Color(0xFF5C5C64),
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
                        if (current == "search") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFC9C9CF) else Color(0xFF5C5C64),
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
                        if (current == "downloads") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFC9C9CF) else Color(0xFF5C5C64),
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
                        if (current == "library") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFC9C9CF) else Color(0xFF5C5C64),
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
                        if (current == "settings") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFC9C9CF) else Color(0xFF5C5C64),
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
