package app.netlify.zaynplay.ui.browse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    meshBase = Color(0xFF0A0A0F),
    blobEmber = Color(0xFF7C2D12),
    blobDeep = Color(0xFF451A03),
    blobDark = Color(0xFF1C0A00),
    ink = Color(0xFFF5F5F4),
    muted = Color(0xFFB8B8C4),
    desc = Color(0xFFD6D6E2),
    glassCard = Color.White.copy(alpha = 0.06f),
    line = Color.White.copy(alpha = 0.14f),
    lineStrong = Color.White.copy(alpha = 0.16f),
    line20 = Color.White.copy(alpha = 0.20f),
    amber = Color(0xFFFB923C),
    amber2 = Color(0xFFF59E0B),
    redOrange1 = Color(0xFFFF2D20),
    redOrange2 = Color(0xFFFF7A18),
    badgeRed2 = Color(0xFFFF3B30),
    solidRed = Color(0xFFE8261C),
    star = Color(0xFFFBBF24),
    providerBlue = Color(0xFF0EA5E9),
)

/** The Smoky colours as a BrowsePalette (dark mode only). bg is
 * Transparent: the mesh is drawn behind the screen. */
fun smokyBrowsePalette(tokens: SmokyBrowseTokens): BrowsePalette =
    BrowsePalette(
        bg = Color.Transparent,
        panel = tokens.glassCard,
        panel2 = tokens.glassCard,
        line = tokens.line,
        ink = tokens.ink,
        ink2 = tokens.muted,
        cardBorder = tokens.line,
        // (v2.1.23 Fix 7) Home's dark value (White .18), NOT
        // tokens.lineStrong (.16) — the pill must match Home's
        // SearchButton border exactly.
        lineStrong = Color.White.copy(alpha = 0.18f),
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
            strokeLineWidth = 2f,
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

/** Bottom dock as the preview's floating pill (`.nav` + `.n-float`):
 * radius 999px, glass card bg, 1px line border, margins 14px top /
 * 22px sides / 16px bottom, padding 8px/6px; items are a 21px Feather
 * icon over an 11px label (gap 3px); the active item is a white-text
 * pill on the #ff2d20 -> #ff7a18 gradient (padding 8px/16px). The
 * CSS box-shadow is NOT drawn (see file header). Every item
 * navigates — a non-working button never ships. `current` is
 * "home" | "search" | "library" | "downloads" | "settings" | "".
 * The preview's Details phone shows Home active, so Details passes
 * "home". */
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
    val muted = pal.ink2
    val g1 = tokens?.redOrange1 ?: Color(0xFFFF2D20)
    val g2 = tokens?.redOrange2 ?: Color(0xFFFF7A18)
    Box(
        modifier = Modifier.fillMaxWidth()
            .padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                // (v2.1.29 C3) Solid #19191D in dark (like Home's dock):
                // glass over the scrolling poster grid was unreadable.
                .background(
                    if (tokens != null) Color(0xFF19191D) else pal.panel,
                    RoundedCornerShape(999.dp),
                )
                .border(1.dp, pal.line, RoundedCornerShape(999.dp))
                .padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmokyBrowseDockItem("Home", SmokyBrowseIconKind.HOME, current == "home", muted, g1, g2, onHome)
            SmokyBrowseDockItem("Search", SmokyBrowseIconKind.SEARCH, current == "search", muted, g1, g2, onSearch)
            SmokyBrowseDockItem("Library", SmokyBrowseIconKind.LIBRARY, current == "library", muted, g1, g2, onLibrary)
            SmokyBrowseDockItem("Downloads", SmokyBrowseIconKind.DOWNLOADS, current == "downloads", muted, g1, g2, onDownloads)
            SmokyBrowseDockItem("Settings", SmokyBrowseIconKind.SETTINGS, current == "settings", muted, g1, g2, onSettings)
        }
    }
}

@Composable
private fun SmokyBrowseDockItem(
    label: String,
    icon: SmokyBrowseIconKind,
    active: Boolean,
    muted: Color,
    gradient1: Color,
    gradient2: Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .then(
                if (active) Modifier.background(
                    Brush.horizontalGradient(listOf(gradient1, gradient2)),
                ) else Modifier,
            )
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        SmokyBrowseIcon(icon, if (active) Color.White else muted, size = 21.dp)
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            color = if (active) Color.White else muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}
