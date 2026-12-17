package app.netlify.zaynplay.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * (TEST Liquid Glass UI — preview v6 material, exact CSS values.)
 * Preview .g: linear-gradient(135deg, rgba(255,255,255,.30),
 * rgba(255,255,255,.10) 45%, rgba(255,255,255,.18));
 * backdrop blur(20px) saturate(200%); inset specular rims
 * (top .65, bottom .16, left .25) + drop shadow.
 * Dim Light .g: .50/.24/.37, rims .9 / rgba(20,24,40,.06) / .4.
 * Compose has no backdrop-filter, so the material is drawn as
 * the same translucent gradient + specular rim over the themed
 * wallpaper (GlassWallpaper), whose saturated radial glows are
 * what shows through the glass — visually the preview's effect.
 */
fun glassBrush(forceDark: Boolean = false): Brush {
    // (TEST fix, owner screenshots 2026-12-17) Compose has no
    // backdrop blur, so translucent-white-only glass was nearly
    // invisible over posters: navbar icons/labels unreadable and
    // the drop shadow showed THROUGH cards as an offset inner
    // rectangle. The material now carries a near-opaque themed
    // base (dark: bg3->bg1->bg2; dim: white->bg1->bg2) with the
    // specular rim on top — still glass-tinted, always readable.
    val t = GlassThemes.effective(forceDark)
    return if (t.dark) Brush.linearGradient(
        0f to t.bg3.copy(alpha = 0.92f),
        0.45f to t.bg1.copy(alpha = 0.95f),
        1f to t.bg2.copy(alpha = 0.97f),
        start = Offset.Zero, end = Offset.Infinite,
    ) else Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.94f),
        0.45f to t.bg1.copy(alpha = 0.95f),
        1f to t.bg2.copy(alpha = 0.96f),
        start = Offset.Zero, end = Offset.Infinite,
    )
}

/** Stronger sheet glass (preview .sheet / dim sheet gradient). */
fun glassSheetBrush(forceDark: Boolean = false): Brush {
    val t = GlassThemes.effective(forceDark)
    return if (t.dark) Brush.linearGradient(
        listOf(Color(0xFF2A2E3E).copy(alpha = 0.92f), Color(0xFF14161F).copy(alpha = 0.94f)),
        start = Offset.Zero, end = Offset.Infinite,
    ) else Brush.linearGradient(
        listOf(Color(0xFFEEF1F8).copy(alpha = 0.88f), Color(0xFFDEE3EE).copy(alpha = 0.82f)),
        start = Offset.Zero, end = Offset.Infinite,
    )
}

fun glassRimBrush(forceDark: Boolean = false): Brush {
    val t = GlassThemes.effective(forceDark)
    return if (t.dark) Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 0.65f), Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.16f)),
    ) else Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 0.90f), Color.White.copy(alpha = 0.45f), Color(0xFF141824).copy(alpha = 0.08f)),
    )
}

/** The preview glass surface: shadow + translucent gradient +
 *  specular rim + top inner highlight. Use for every card, chip,
 *  grouped list, search field, button and bar. */
fun Modifier.glassSurface(
    shape: Shape,
    elevation: Dp = 14.dp,
    forceDark: Boolean = false,
): Modifier = this
    .shadow(elevation, shape, clip = false)
    .clip(shape)
    .background(glassBrush(forceDark), shape)
    .border(1.dp, glassRimBrush(forceDark), shape)
    .drawWithContent {
        drawContent()
        // inset 0 1px 0 specular top edge
        drawLine(
            color = Color.White.copy(alpha = if (GlassThemes.effective(forceDark).dark) 0.55f else 0.85f),
            start = Offset(size.width * 0.08f, 1f),
            end = Offset(size.width * 0.92f, 1f),
            strokeWidth = 1.5f,
        )
    }

/** Ink-filled selected surface (preview .pchip.on / .primarybtn /
 *  libseg thumb: background var(--ink), color var(--onink)). */
fun Modifier.inkSurface(shape: Shape, elevation: Dp = 10.dp): Modifier = this
    .shadow(elevation, shape, clip = false)
    .clip(shape)
    .background(GlassThemes.current.ink, shape)
    .border(1.dp, Color.White.copy(alpha = 0.35f), shape)

/** Accent gradient surface (avatar, premium pill, progress). */
fun Modifier.accentSurface(shape: Shape, elevation: Dp = 10.dp): Modifier = this
    .shadow(elevation, shape, clip = false)
    .clip(shape)
    .background(
        Brush.linearGradient(
            listOf(GlassThemes.current.accent1, GlassThemes.current.accent2),
            start = Offset.Zero, end = Offset.Infinite,
        ),
        shape,
    )
    .border(1.dp, Color.White.copy(alpha = 0.45f), shape)

/**
 * Preview wallpaper: saturated radial glows (accent top-right,
 * accent2 left, glow bottom) over the theme's linear base.
 * Drawn behind every screen; glass surfaces float over it.
 */
@Composable
fun GlassWallpaper(modifier: Modifier = Modifier) {
    val t = GlassThemes.current
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(listOf(t.bg1, t.bg2)),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(t.accent1.copy(alpha = if (t.dark) 0.42f else 0.55f), Color.Transparent),
                center = Offset(size.width * 0.88f, -size.height * 0.04f),
                radius = size.width * 1.05f,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(t.accent2.copy(alpha = if (t.dark) 0.36f else 0.42f), Color.Transparent),
                center = Offset(-size.width * 0.08f, size.height * 0.48f),
                radius = size.width * 0.98f,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(t.bg3.copy(alpha = if (t.dark) 0.55f else 0.45f), Color.Transparent),
                center = Offset(size.width * 0.78f, size.height * 1.06f),
                radius = size.width * 1.0f,
            ),
        )
        // screenwrap sheen: linear-gradient(115deg, white .14, transparent 32%)
        drawRect(
            brush = Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.10f),
                0.32f to Color.Transparent,
                start = Offset.Zero,
                end = Offset(size.width, size.height * 0.6f),
            ),
        )
    }
}

/** Spring used across the preview: cubic-bezier(.34,1.4,.64,1). */
val GlassSpring = CubicBezierEasing(0.34f, 1.4f, 0.64f, 1f)

/**
 * Preview floating Liquid Glass tab bar, exact: left/right 16,
 * bottom 22, height 68, radius 999, glass material; sliding
 * bubble (top/bottom/left 5, white gradient .42->.16 dark /
 * .95->.55 dim, specular rim) spring 650ms; icon 23dp scale
 * 1.14 selected, label 9.5sp semibold, selected ink / muted sub.
 * [icon] receives (index, fg colour, selected).
 */
@Composable
fun LiquidGlassTabBar(
    selectedIndex: Int,
    labels: List<String>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (Int, Color, Boolean) -> Unit,
) {
    val t = GlassThemes.current
    val slide = remember { Animatable(ZaynNavbarSlide.lastIndex.toFloat()) }
    LaunchedEffect(selectedIndex) {
        if (slide.value != selectedIndex.toFloat()) {
            slide.animateTo(selectedIndex.toFloat(), tween(650, easing = GlassSpring))
        }
        ZaynNavbarSlide.lastIndex = selectedIndex
    }
    Box(
        modifier = modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().height(68.dp)
                .glassSurface(RoundedCornerShape(999.dp), elevation = 22.dp)
                .padding(5.dp),
        ) {
            val slot = maxWidth / labels.size
            val bubbleBrush = if (t.dark) Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0.98f), Color.White.copy(alpha = 0.88f)),
            ) else Brush.verticalGradient(
                listOf(t.ink.copy(alpha = 0.98f), t.ink.copy(alpha = 0.90f)),
            )
            Box(
                modifier = Modifier.width(slot).fillMaxHeight()
                    .offset(x = slot * slide.value)
                    .shadow(10.dp, RoundedCornerShape(999.dp), clip = false)
                    .clip(RoundedCornerShape(999.dp))
                    .background(bubbleBrush, RoundedCornerShape(999.dp))
                    .border(1.dp, glassRimBrush(), RoundedCornerShape(999.dp)),
            )
            Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                labels.forEachIndexed { i, label ->
                    val selected = i == selectedIndex
                    val fg by animateColorAsState(
                        // Selected sits on the solid bubble (white in
                        // dark -> onInk; ink in dim -> white);
                        // unselected is full ink at 82% so it stays
                        // readable over any poster (owner screenshot).
                        when {
                            selected && t.dark -> t.onInk
                            selected -> Color.White
                            else -> t.ink.copy(alpha = 0.82f)
                        },
                        tween(350), label = "glassNavFg",
                    )
                    val scale by animateFloatAsState(
                        if (selected) 1.14f else 1f,
                        tween(550, easing = GlassSpring), label = "glassNavScale",
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onSelect(i) },
                    ) {
                        Box(
                            modifier = Modifier.graphicsLayer(
                                scaleX = scale, scaleY = scale,
                                translationY = if (selected) -2f else 0f,
                            ),
                        ) { icon(i, fg, selected) }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            label, color = fg, fontSize = 9.5.sp, lineHeight = 11.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                        )
                    }
                }
            }
        }
    }
}


/**
 * (TEST Liquid Glass v6 fidelity) SF-Symbols-like icon set drawn
 * from 24-grid path data: bold rounded strokes (2.15) unselected,
 * filled silhouettes when [filled] (tab-bar selected state, hero
 * check, play/star always filled). Replaces the thin Feather
 * strokes and text glyphs (✕ ✓ + ‹ ▶ ☷) that read as web icons
 * next to the preview. No new dependency; same PathParser idiom
 * the Feather icons used.
 */
enum class GlassIconKind {
    HOME, SEARCH, BOOK, BOOKMARK, DOWNLOAD, SLIDERS, PLUS, MINUS,
    CHECK, X, CHEVRON_LEFT, CHEVRON_RIGHT, PLAY, PAUSE, TRASH,
    INFO, RESTART, EXTERNAL, CLOCK, WARNING, LIST, GRID, STAR,
}

private fun glassIconPaths(kind: GlassIconKind, filled: Boolean): Triple<String, String, Boolean> {
    // (main, detail, mainIsFilled) — detail is always stroked,
    // except filled cut-outs which ride inside main via EvenOdd.
    return when (kind) {
        GlassIconKind.HOME -> if (filled) Triple(
            "M4.6 10.6 L12 4.2 L19.4 10.6 V18.4 a1.6 1.6 0 0 1-1.6 1.6 H6.2 a1.6 1.6 0 0 1-1.6-1.6 Z " +
                "M9.9 20 V14.4 a2.1 2.1 0 0 1 4.2 0 V20 Z", "", true)
        else Triple(
            "M4.6 10.6 L12 4.2 L19.4 10.6 V18.4 a1.6 1.6 0 0 1-1.6 1.6 H6.2 a1.6 1.6 0 0 1-1.6-1.6 Z",
            "M9.9 20 V14.4 a2.1 2.1 0 0 1 4.2 0 V20", false)
        GlassIconKind.SEARCH -> Triple(
            "M4.6 10.9a6.3 6.3 0 1 0 12.6 0a6.3 6.3 0 1 0-12.6 0z M15.5 15.5 L20.4 20.4", "", false)
        GlassIconKind.BOOK -> Triple(
            "M12 6.4 C10.1 4.9 7.2 4.5 4.4 5 V18.4 C7.2 17.9 10.1 18.3 12 19.8 " +
                "C13.9 18.3 16.8 17.9 19.6 18.4 V5 C16.8 4.5 13.9 4.9 12 6.4 Z",
            if (filled) "" else "M12 6.4 V19.8", filled)
        GlassIconKind.BOOKMARK -> Triple(
            "M6.8 3.8h10.4a1 1 0 0 1 1 1V20l-6.2-4.2L5.8 20V4.8a1 1 0 0 1 1-1z", "", filled)
        GlassIconKind.DOWNLOAD -> if (filled) Triple(
            "M3.4 12a8.6 8.6 0 1 0 17.2 0a8.6 8.6 0 1 0-17.2 0z " +
                "M10.9 6.2h2.2v5l2.5-2.5 1.5 1.5L12 15.3l-5.1-5.1 1.5-1.5L10.9 11.2z", "", true)
        else Triple(
            "M3.4 12a8.6 8.6 0 1 0 17.2 0a8.6 8.6 0 1 0-17.2 0z",
            "M12 7.4 V15 M8.7 11.9 L12 15.2 L15.3 11.9", false)
        GlassIconKind.SLIDERS -> Triple(
            "M4.2 7h15.6 M4.2 12h15.6 M4.2 17h15.6",
            "M13.2 7a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z " +
                "M6.4 12a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z " +
                "M14.6 17a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z", false)
        GlassIconKind.PLUS -> Triple("M12 5v14 M5 12h14", "", false)
        GlassIconKind.MINUS -> Triple("M5 12h14", "", false)
        GlassIconKind.CHECK -> Triple("M4.8 12.6 L9.6 17.2 L19.2 6.8", "", false)
        GlassIconKind.X -> Triple("M6 6 L18 18 M18 6 L6 18", "", false)
        GlassIconKind.CHEVRON_LEFT -> Triple("M14.8 4.8 L8 12 L14.8 19.2", "", false)
        GlassIconKind.CHEVRON_RIGHT -> Triple("M9.2 4.8 L16 12 L9.2 19.2", "", false)
        GlassIconKind.PLAY -> Triple(
            "M8.5 5.8v12.4c0 .9 1 1.5 1.8 1l9-6.2c.7-.5.7-1.5 0-2l-9-6.2c-.8-.5-1.8.1-1.8 1z",
            "", true)
        GlassIconKind.PAUSE -> Triple(
            "M7 5h3.4v14H7z M13.6 5H17v14h-3.4z", "", true)
        GlassIconKind.TRASH -> Triple(
            "M4.4 6.8h15.2 M9.4 6.8V5a1.2 1.2 0 0 1 1.2-1.2h2.8A1.2 1.2 0 0 1 14.6 5v1.8 " +
                "M6.6 6.8l.9 12.2a1.6 1.6 0 0 0 1.6 1.5h5.8a1.6 1.6 0 0 0 1.6-1.5l.9-12.2",
            "M10 10.6v6 M14 10.6v6", false)
        GlassIconKind.INFO -> Triple(
            "M3.4 12a8.6 8.6 0 1 0 17.2 0a8.6 8.6 0 1 0-17.2 0z",
            "M12 11.2v5 M12 7.6h.01", false)
        GlassIconKind.RESTART -> Triple(
            "M4.2 12a7.8 7.8 0 1 0 2.4-5.6 M4.2 3.8v4.6h4.6", "", false)
        GlassIconKind.EXTERNAL -> Triple(
            "M17.6 13.4v5.4a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V9.2a2 2 0 0 1 2-2h5.4 " +
                "M14.6 4h5.4v5.4 M19.8 4.2 L11.4 12.6", "", false)
        GlassIconKind.CLOCK -> Triple(
            "M3.4 12a8.6 8.6 0 1 0 17.2 0a8.6 8.6 0 1 0-17.2 0z",
            "M12 7.4V12l3.4 2", false)
        GlassIconKind.WARNING -> Triple(
            "M12 4.4 L21 19.4H3 Z", "M12 10v4.2 M12 16.8h.01", false)
        GlassIconKind.LIST -> Triple(
            "M9 6.4h11 M9 12h11 M9 17.6h11",
            "M4.6 6.4h.01 M4.6 12h.01 M4.6 17.6h.01", false)
        GlassIconKind.GRID -> Triple(
            "M4.4 4.4h6.4v6.4H4.4z M13.2 4.4h6.4v6.4h-6.4z " +
                "M4.4 13.2h6.4v6.4H4.4z M13.2 13.2h6.4v6.4h-6.4z", "", filled)
        GlassIconKind.STAR -> Triple(
            "M12 3.6l2.6 5.3 5.8.8-4.2 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8-4.2-4.1 5.8-.8z",
            "", true)
    }
}

@Composable
fun GlassIcon(
    kind: GlassIconKind,
    color: Color,
    size: Dp = 22.dp,
    filled: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val vector = remember(kind, color, filled) {
        val (main, detail, mainFilled) = glassIconPaths(kind, filled)
        val builder = ImageVector.Builder(
            name = "glass-${kind.name.lowercase()}-${if (filled) "fill" else "line"}",
            defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = 24f, viewportHeight = 24f,
        )
        builder.addPath(
            pathData = PathParser().parsePathString(main).toNodes(),
            pathFillType = PathFillType.EvenOdd,
            fill = if (mainFilled) SolidColor(color) else null,
            stroke = if (mainFilled) null else SolidColor(color),
            strokeLineWidth = if (filled) 2.55f else 2.15f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        if (detail.isNotEmpty()) {
            // Slider knobs are filled discs (SF slider look); every
            // other detail is a slightly lighter bold stroke.
            val knobFill = kind == GlassIconKind.SLIDERS
            builder.addPath(
                pathData = PathParser().parsePathString(detail).toNodes(),
                pathFillType = PathFillType.EvenOdd,
                fill = if (knobFill) SolidColor(color) else null,
                stroke = SolidColor(color),
                strokeLineWidth = 2.0f,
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
 * Distinct colourful gradient tiles (preview iOS-settings idiom):
 * provider badges, cast initials, episode tiles and sheet-row
 * icons each get their own stable hue from the seed, instead of
 * every tile sharing the theme accent. White glyph on top.
 */
private val GLASS_TILE_PAIRS = listOf(
    Color(0xFF5AC8FA) to Color(0xFF0A84FF), // blue
    Color(0xFFBF5AF2) to Color(0xFF7D2AE8), // purple
    Color(0xFFFF6482) to Color(0xFFFF375F), // pink
    Color(0xFFFFB340) to Color(0xFFFF7A18), // orange
    Color(0xFF30D158) to Color(0xFF0A9D58), // green
    Color(0xFF40C8E0) to Color(0xFF087F8C), // teal
    Color(0xFF7D7AFF) to Color(0xFF5E5CE6), // indigo
    Color(0xFFFF6961) to Color(0xFFE8261C), // red
)

fun glassTilePair(seed: String): Pair<Color, Color> =
    GLASS_TILE_PAIRS[(seed.hashCode() and Int.MAX_VALUE) % GLASS_TILE_PAIRS.size]

fun glassTileBrush(seed: String): Brush {
    val (a, b) = glassTilePair(seed)
    return Brush.linearGradient(listOf(a, b), start = Offset.Zero, end = Offset.Infinite)
}

/** Colourful tile surface with the glass specular rim. */
fun Modifier.tileSurface(shape: Shape, seed: String, elevation: Dp = 8.dp): Modifier = this
    .shadow(elevation, shape, clip = false)
    .clip(shape)
    .background(glassTileBrush(seed), shape)
    .border(1.dp, Color.White.copy(alpha = 0.45f), shape)
    .drawWithContent {
        drawContent()
        drawLine(
            color = Color.White.copy(alpha = 0.55f),
            start = Offset(size.width * 0.12f, 1f),
            end = Offset(size.width * 0.88f, 1f),
            strokeWidth = 1.5f,
        )
    }

/** 32dp (default) colourful icon tile, white SF-like glyph. */
@Composable
fun GlassIconTile(
    kind: GlassIconKind,
    seed: String,
    size: Dp = 32.dp,
    radius: Dp = 10.dp,
    filled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.size(size).tileSurface(RoundedCornerShape(radius), seed),
        contentAlignment = Alignment.Center,
    ) {
        GlassIcon(kind, Color.White, size = size * 0.58f, filled = filled)
    }
}
