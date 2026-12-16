package app.netlify.zaynplay.ui.browse

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.draw.shadow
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
    meshBase = Color(0xFF000000),
    blobEmber = Color(0xFF000000),
    blobDeep = Color(0xFF000000),
    blobDark = Color(0xFF000000),
    ink = Color(0xFFFFFFFF),
    muted = Color(0xFFD9D9DE),
    desc = Color(0xFFD9D9DE),
    glassCard = Color(0xFF161618),
    line = Color(0xFF2B2B30),
    lineStrong = Color.White.copy(alpha = 0.16f),
    line20 = Color.White.copy(alpha = 0.20f),
    amber = Color(0xFFFFFFFF),
    amber2 = Color(0xFFFFFFFF),
    redOrange1 = Color(0xFFFFFFFF),
    redOrange2 = Color(0xFFFFFFFF),
    badgeRed2 = Color(0xFFFFFFFF),
    solidRed = Color(0xFFFFFFFF),
    star = Color(0xFFFFFFFF),
    providerBlue = Color(0xFF262626),
)

/** The Smoky colours as a BrowsePalette (dark mode only). bg is
 * Transparent: the mesh is drawn behind the screen. */
fun smokyBrowsePalette(tokens: SmokyBrowseTokens): BrowsePalette =
    BrowsePalette(
        bg = Color(0xFF000000),
        panel = tokens.glassCard,
        panel2 = Color(0xFF222226),
        line = tokens.line,
        ink = tokens.ink,
        ink2 = tokens.muted,
        cardBorder = tokens.line,
        // (v2.1.23 Fix 7) Home's dark value (White .18), NOT
        // tokens.lineStrong (.16) — the pill must match Home's
        // SearchButton border exactly.
        lineStrong = Color(0xFF2B2B30),
        gradient1 = tokens.redOrange1,
        gradient2 = tokens.redOrange2,
        onGradient = Color(0xFF000000),
    )

/** Gradient mesh background: base #0a0a0f + the three preview radial
 * blobs, each fading to transparent at 70%. */
@Composable
fun SmokyBrowseMeshBackground(tokens: SmokyBrowseTokens, modifier: Modifier = Modifier) {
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
            blob(0.20f, 0.05f, 160.dp, 110.dp, tokens.blobEmber)
            blob(0.85f, 0.30f, 150.dp, 100.dp, tokens.blobDeep)
            blob(0.50f, 0.95f, 140.dp, 110.dp, tokens.blobDark)
        }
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
            .background(tokens.glassCard, RoundedCornerShape(16.dp))
            .border(1.dp, tokens.line, RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) { content() }
}

/** Dark-mode gate for the Smoky theme (existing mechanism). */
@Composable
fun isSmokyBrowseDark(): Boolean = isSystemInDarkTheme()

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

/** (v2.1.30) Bottom navigation — owner's reference design,
 * same-to-same on every screen: a FLOATING rounded-full pill with
 * 16dp side margins, floating 10dp above the navigation-bar inset,
 * dark translucent glass bg rgba(20,20,24,.78) so content scrolls
 * full screen behind/under it to the bottom edge (no black band),
 * 1dp white-14% border, soft shadow. Items: white 22dp Feather
 * icon over an 11sp white label, equal slots; the ACTIVE item sits
 * in a lighter grey pill rgba(255,255,255,.16) (animated), white
 * icon+label — no orange gradient any more. Identical values in
 * Home (`SmokyHomeDock`) and Account (`SmokyDock`). `current` is
 * "home" | "search" | "library" | "downloads" | "settings" | "".
 * Details passes "home". Every item navigates. */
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
    // (v2.1.30 B&W) Light mode: light glass pill, dark icons/labels,
    // grey active pill — same shape as dark.
    val dark = isSystemInDarkTheme()
    val dockBg = if (dark) Color(0xFF1C1C1F).copy(alpha = 0.92f) else Color(0xFFFFFFFF).copy(alpha = 0.92f)
    val dockBorder = if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.12f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(14.dp, RoundedCornerShape(999.dp))
                .clip(RoundedCornerShape(999.dp))
                .background(dockBg, RoundedCornerShape(999.dp))
                .border(1.dp, dockBorder, RoundedCornerShape(999.dp))
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmokyBrowseDockItem("Home", SmokyBrowseIconKind.HOME, current == "home", dark, dockBg, onHome)
            SmokyBrowseDockItem("Search", SmokyBrowseIconKind.SEARCH, current == "search", dark, dockBg, onSearch)
            SmokyBrowseDockItem("Downloads", SmokyBrowseIconKind.DOWNLOADS, current == "downloads", dark, dockBg, onDownloads)
            SmokyBrowseDockItem("Library", SmokyBrowseIconKind.LIBRARY, current == "library", dark, dockBg, onLibrary)
            SmokyBrowseDockItem("Settings", SmokyBrowseIconKind.SETTINGS, current == "settings", dark, dockBg, onSettings)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.SmokyBrowseDockItem(
    label: String,
    icon: SmokyBrowseIconKind,
    active: Boolean,
    dark: Boolean,
    knobBg: Color,
    onClick: () -> Unit,
) {
    val fg = if (dark) { if (active) Color.White else Color(0xFF7C7C7C) } else { if (active) Color.Black else Color(0xFFA8A8A8) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(vertical = 7.dp),
    ) {
        IosLineNavIcon(icon, fg, knobBg, size = 21.dp)
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            color = fg,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    }
}
