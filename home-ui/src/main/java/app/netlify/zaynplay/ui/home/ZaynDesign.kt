package app.netlify.zaynplay.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * (v2.1.52) One design language for every page, taken from the
 * Settings hub the owner picked in v2.1.51: iOS-style gradient icon
 * tiles (32dp, radius 10, top sheen, specular rim, bold white glyph),
 * grouped radius-26 lists and the same nine tile colours everywhere.
 * Page backgrounds stay the app's black-and-white Dark/Light
 * gradients — only the icon/row language is shared, no themes.
 * home-ui is the one module every other UI module depends on, so
 * the tokens live here and every screen reads the exact same values.
 */
object ZaynTiles {
    // (v2.1.61 owner pick) Icon preview design 8 "iOS Vibrant":
    // exact preview c1 -> c2 pairs; deepFor() carries the preview
    // --deep third stop used at 118% of the 135deg gradient.
    val profiles = Color(0xFFC084FC) to Color(0xFF7C3AED)
    val general = Color(0xFF9DB2CC) to Color(0xFF54637C)
    val providers = Color(0xFF2FD8C4) to Color(0xFF0D9488)
    val playback = Color(0xFFFB7D92) to Color(0xFFEF2440)
    val media = Color(0xFFFFC24D) to Color(0xFFF97316)
    val language = Color(0xFF4FC3F7) to Color(0xFF2563EB)
    val update = Color(0xFF5BE584) to Color(0xFF16A34A)
    val backup = Color(0xFF8B8BF5) to Color(0xFF4F46E5)
    val about = Color(0xFFC9C9CF) to Color(0xFF8E8E93)

    // Navbar colours from the same preview (design 8): Home
    // orange-red, Search magenta, Downloads teal, Library blue,
    // Settings yellow — each tab its own vibrant tile.
    val navHome = Color(0xFFFF9A5C) to Color(0xFFF43F2E)
    val navSearch = Color(0xFFE879F9) to Color(0xFFA21CAF)
    val navDownloads = Color(0xFF2FD8C4) to Color(0xFF0D9488)
    val navLibrary = Color(0xFF5B8CFF) to Color(0xFF1D3FD1)
    val navSettings = Color(0xFFFFE14D) to Color(0xFFF59E0B)

    /** Preview --deep third gradient stop for a tile pair. */
    fun deepFor(colors: Pair<Color, Color>): Color = when (colors) {
        profiles -> Color(0xFF6D28D9)
        general -> Color(0xFF475569)
        providers, navDownloads -> Color(0xFF0F766E)
        playback -> Color(0xFFBE123C)
        media, navHome -> Color(0xFFC2410C)
        language -> Color(0xFF1D4ED8)
        update -> Color(0xFF15803D)
        backup -> Color(0xFF4338CA)
        about -> Color(0xFF52525B)
        navSearch -> Color(0xFFA21CAF)
        navLibrary -> Color(0xFF1E40AF)
        navSettings -> Color(0xFFA16207)
        else -> colors.second
    }

    /** Facebook-style verified blue. */
    val verifiedBlue = Color(0xFF1877F2)

    val all = listOf(
        profiles, general, providers, playback, media,
        language, update, backup, about,
    )

    /** Stable per-name tile (provider badges, cast, episodes): the
     * same name always gets the same colour on every page. */
    fun forName(name: String): Pair<Color, Color> {
        var h = 0
        for (c in name) h = h * 31 + c.code
        return all[((h % all.size) + all.size) % all.size]
    }

    fun forIndex(index: Int): Pair<Color, Color> =
        all[((index % all.size) + all.size) % all.size]
}

enum class ZaynGlyph {
    HOME, SEARCH, LIBRARY, DOWNLOAD, SETTINGS, SLIDERS, GRID,
    PLAY, FILM, EYE, GLOBE, INFO, USERS, MOON, SUN, UPDATE,
    BACKUP, CHECK, STAR, HEART, PLUS, X, BELL, LOCK, MAIL,
    PHONE, CALENDAR, LIST, CLOCK, SHARE, TRASH, EDIT, SERVER, CHEVRON_RIGHT,
}

private data class GlyphPath(
    val stroke: String = "",
    val fill: String? = null,
    val fillAlpha: Float = 1f,
    val strokeWidth: Float = 2f,
)

// Same bold SF-Symbols-feeling paths as the Settings hub glyphs
// (account-ui SettingsGlyph), extended for the other pages.
private fun glyphPath(kind: ZaynGlyph): GlyphPath = when (kind) {
    ZaynGlyph.HOME -> GlyphPath(
        stroke = "M3 9.5L12 3l9 6.5V20a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 20z M9.5 21.5v-7h5v7",
    )
    ZaynGlyph.SEARCH -> GlyphPath(
        stroke = "M4 11a7 7 0 1 0 14 0a7 7 0 1 0-14 0z M16.2 16.2L21 21",
        strokeWidth = 2.2f,
    )
    ZaynGlyph.LIBRARY -> GlyphPath(
        stroke = "M12 6.5C10 5 7.5 4.5 4 4.5v14c3.5 0 6 .5 8 2 2-1.5 4.5-2 8-2v-14c-3.5 0-6 .5-8 2z M12 6.5v14",
    )
    ZaynGlyph.DOWNLOAD -> GlyphPath(
        stroke = "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0z M12 7.5V15 M8.8 12L12 15.2l3.2-3.2",
    )
    ZaynGlyph.UPDATE -> GlyphPath(
        stroke = "M12 4v10.5 M6.8 10L12 15.2l5.2-5.2 M4.5 20h15",
        strokeWidth = 2.2f,
    )
    ZaynGlyph.SETTINGS -> GlyphPath(
        stroke = "M4 7h8.8 M17.2 7H20 M4 12h2.8 M11.2 12H20 M4 17h10.8 M19.2 17H20 " +
            "M12.8 7a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z " +
            "M6.8 12a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z " +
            "M14.8 17a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z",
    )
    ZaynGlyph.SLIDERS -> GlyphPath(
        stroke = "M4 7h8.8 M17.2 7H20 M4 12h2.8 M11.2 12H20 M4 17h10.8 M19.2 17H20",
        fill = "M12.8 7a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z " +
            "M6.8 12a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z " +
            "M14.8 17a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z",
    )
    ZaynGlyph.GRID -> GlyphPath(
        fill = "M6 3.5h2a2 2 0 0 1 2 2v2a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-2a2 2 0 0 1 2-2z " +
            "M16 3.5h2a2 2 0 0 1 2 2v2a2 2 0 0 1-2 2h-2a2 2 0 0 1-2-2v-2a2 2 0 0 1 2-2z " +
            "M6 14.5h2a2 2 0 0 1 2 2v2a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-2a2 2 0 0 1 2-2z " +
            "M16 14.5h2a2 2 0 0 1 2 2v2a2 2 0 0 1-2 2h-2a2 2 0 0 1-2-2v-2a2 2 0 0 1 2-2z",
    )
    ZaynGlyph.PLAY -> GlyphPath(
        stroke = "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0z",
        fill = "M10 8.2l6 3.8-6 3.8z",
    )
    ZaynGlyph.FILM -> GlyphPath(
        stroke = "M6 5h12a2.5 2.5 0 0 1 2.5 2.5v9A2.5 2.5 0 0 1 18 19H6a2.5 2.5 0 0 1-2.5-2.5v-9A2.5 2.5 0 0 1 6 5z M3.5 9h17 M7.5 5v14 M16.5 5v14",
    )
    ZaynGlyph.EYE -> GlyphPath(
        stroke = "M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z",
        fill = "M9.4 12a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0-5.2 0z",
    )
    ZaynGlyph.GLOBE -> GlyphPath(
        stroke = "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0z M3.5 12h17 " +
            "M12 3.5a13 13 0 0 1 3.4 8.5 13 13 0 0 1-3.4 8.5 13 13 0 0 1-3.4-8.5 13 13 0 0 1 3.4-8.5z",
    )
    ZaynGlyph.INFO -> GlyphPath(
        stroke = "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0z M12 11v5.5",
        fill = "M10.7 7.8a1.3 1.3 0 1 0 2.6 0a1.3 1.3 0 1 0-2.6 0z",
    )
    ZaynGlyph.USERS -> GlyphPath(
        stroke = "M5.8 8a3.2 3.2 0 1 0 6.4 0a3.2 3.2 0 1 0-6.4 0z " +
            "M14.4 9a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0-5.2 0z " +
            "M2.8 19.5c.7-3.4 3-5 6.2-5s5.5 1.6 6.2 5 M16.4 14.7c2.4.3 4.1 1.8 4.8 4.8",
    )
    ZaynGlyph.MOON -> GlyphPath(
        fill = "M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z",
    )
    ZaynGlyph.SUN -> GlyphPath(
        stroke = "M8 12a4 4 0 1 0 8 0a4 4 0 1 0-8 0z M12 2.5v2.2 M12 19.3v2.2 " +
            "M4.6 4.6l1.6 1.6 M17.8 17.8l1.6 1.6 M2.5 12h2.2 M19.3 12h2.2 " +
            "M4.6 19.4l1.6-1.6 M17.8 6.2l1.6-1.6",
    )
    ZaynGlyph.BACKUP -> GlyphPath(
        stroke = "M12 3l8 4.5v9L12 21l-8-4.5v-9z M4 7.5l8 4.5 8-4.5 M12 12v9",
    )
    ZaynGlyph.CHECK -> GlyphPath(stroke = "M4 12.5l5 5L20 6.5", strokeWidth = 2.6f)
    ZaynGlyph.STAR -> GlyphPath(
        fill = "M12 2.5l2.9 6 6.6.9-4.8 4.6 1.2 6.5L12 17.4l-5.9 3.1 1.2-6.5L2.5 9.4l6.6-.9z",
    )
    ZaynGlyph.HEART -> GlyphPath(
        fill = "M12 20.5s-7.5-4.6-9.3-9C1.3 8 3.4 4.5 6.9 4.5c2 0 3.9 1.1 5.1 2.9 1.2-1.8 3.1-2.9 5.1-2.9 3.5 0 5.6 3.5 4.2 7-1.8 4.4-9.3 9-9.3 9z",
    )
    ZaynGlyph.PLUS -> GlyphPath(stroke = "M12 5v14 M5 12h14", strokeWidth = 2.6f)
    ZaynGlyph.X -> GlyphPath(stroke = "M6 6l12 12 M18 6L6 18", strokeWidth = 2.6f)
    ZaynGlyph.BELL -> GlyphPath(
        stroke = "M18 16v-5a6 6 0 1 0-12 0v5l-1.8 3.2a1 1 0 0 0 .9 1.5h13.8a1 1 0 0 0 .9-1.5z",
        fill = "M9.8 20a2.4 2.4 0 0 0 4.4 0z",
    )
    ZaynGlyph.LOCK -> GlyphPath(
        stroke = "M7 11V8a5 5 0 0 1 10 0v3",
        fill = "M5.5 11h13a1.5 1.5 0 0 1 1.5 1.5V19a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 19v-6.5A1.5 1.5 0 0 1 5.5 11z",
    )
    ZaynGlyph.MAIL -> GlyphPath(
        stroke = "M4.5 5.5h15A1.5 1.5 0 0 1 21 7v10a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 17V7a1.5 1.5 0 0 1 1.5-1.5z M3.5 7l8.5 6 8.5-6",
    )
    ZaynGlyph.PHONE -> GlyphPath(
        fill = "M6.6 3h3l1.5 4.5-2 1.5a12 12 0 0 0 5.9 5.9l1.5-2L21 14.4v3A2.6 2.6 0 0 1 18.2 20 16.5 16.5 0 0 1 4 5.8 2.6 2.6 0 0 1 6.6 3z",
    )
    ZaynGlyph.CALENDAR -> GlyphPath(
        stroke = "M5 5.5h14A1.5 1.5 0 0 1 20.5 7v12A1.5 1.5 0 0 1 19 20.5H5A1.5 1.5 0 0 1 3.5 19V7A1.5 1.5 0 0 1 5 5.5z M3.5 10h17 M8 3v4 M16 3v4",
        fill = "M7.5 13.5h2v2h-2z M11 13.5h2v2h-2z M14.5 13.5h2v2h-2z",
    )
    ZaynGlyph.LIST -> GlyphPath(
        stroke = "M8.5 6H20 M8.5 12H20 M8.5 18H20",
        fill = "M3.8 6a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0-2.4 0z " +
            "M3.8 12a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0-2.4 0z " +
            "M3.8 18a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0-2.4 0z",
    )
    ZaynGlyph.CLOCK -> GlyphPath(
        stroke = "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0z M12 7.5V12l3.2 2",
    )
    ZaynGlyph.SHARE -> GlyphPath(
        stroke = "M12 15V4 M8 7.5L12 3.5l4 4 M5 12v7A1.5 1.5 0 0 0 6.5 20.5h11A1.5 1.5 0 0 0 19 19v-7",
    )
    ZaynGlyph.TRASH -> GlyphPath(
        stroke = "M4 6.5h16 M9.5 6V4.5A1 1 0 0 1 10.5 3.5h3a1 1 0 0 1 1 1V6 M6 6.5l.8 13A1.5 1.5 0 0 0 8.3 21h7.4a1.5 1.5 0 0 0 1.5-1.5l.8-13 M10 10.5v6 M14 10.5v6",
    )
    ZaynGlyph.EDIT -> GlyphPath(
        fill = "M16.8 3.6a2.3 2.3 0 0 1 3.2 0l.4.4a2.3 2.3 0 0 1 0 3.2L8.6 19 3.5 20.5 5 15.4z",
    )
    ZaynGlyph.SERVER -> GlyphPath(
        stroke = "M5 4h14a1.5 1.5 0 0 1 1.5 1.5v4A1.5 1.5 0 0 1 19 11H5a1.5 1.5 0 0 1-1.5-1.5v-4A1.5 1.5 0 0 1 5 4z " +
            "M5 13.5h14a1.5 1.5 0 0 1 1.5 1.5v4A1.5 1.5 0 0 1 19 20.5H5a1.5 1.5 0 0 1-1.5-1.5v-4A1.5 1.5 0 0 1 5 13.5z",
        fill = "M6.2 7.5a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0-2.4 0z " +
            "M6.2 17a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0-2.4 0z",
    )
    ZaynGlyph.CHEVRON_RIGHT -> GlyphPath(
        stroke = "M9 5l7 7-7 7", strokeWidth = 2.4f,
    )
}

@Composable
fun ZaynGlyphIcon(
    kind: ZaynGlyph, color: Color, size: Dp = 19.dp,
    modifier: Modifier = Modifier, boldStroke: Boolean = false,
) {
    val vector = remember(kind, color, boldStroke) {
        val glyph = glyphPath(kind)
        val builder = ImageVector.Builder(
            name = "zayn-glyph-${kind.name.lowercase()}",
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
                strokeLineWidth = if (boldStroke) 2.4f else glyph.strokeWidth,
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

// CSS saturate(1.25) from the preview, applied per channel.
private fun Color.vibrant(): Color {
    val gray = 0.299f * red + 0.587f * green + 0.114f * blue
    fun ch(c: Float) = (gray + (c - gray) * 1.25f).coerceIn(0f, 1f)
    return Color(ch(red), ch(green), ch(blue), alpha)
}

/**
 * (v2.1.61) Design 8 tile material, shared by every icon tile in
 * the app: 135deg gradient c1 0% -> c2 55% -> deep 118% (the
 * 118% stop lands at 71% of the visible c2->deep run),
 * saturate(1.25), white radial glow top-left, inset top
 * highlight, coloured drop shadow.
 */
private fun vibrantBrush(colors: Pair<Color, Color>): Brush =
    Brush.linearGradient(
        0f to colors.first.vibrant(),
        0.55f to colors.second.vibrant(),
        1f to lerp(colors.second, ZaynTiles.deepFor(colors), 0.71f).vibrant(),
        start = Offset.Zero, end = Offset.Infinite,
    )

@Composable
private fun VibrantGlow() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val centre = Offset(size.width * 0.12f, size.height * 0.05f)
        val radius = size.width * 0.85f
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.40f), Color.Transparent),
                center = centre, radius = radius,
            ),
            radius = radius, center = centre,
        )
    }
}

/** The Settings-hub icon tile, shared verbatim by every page. */
@Composable
fun ZaynIconTile(
    kind: ZaynGlyph, colors: Pair<Color, Color>,
    modifier: Modifier = Modifier, size: Dp = 32.dp,
) {
    val shape = RoundedCornerShape(when { size >= 40.dp -> 15.dp; size >= 30.dp -> 11.dp; size >= 26.dp -> 9.dp; else -> 8.dp })
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                8.dp, shape, clip = false,
                ambientColor = colors.second, spotColor = colors.second,
            )
            .clip(shape)
            .background(vibrantBrush(colors), shape)
            .border(1.dp, Color.White.copy(alpha = 0.50f), shape),
        contentAlignment = Alignment.Center,
    ) {
        VibrantGlow()
        // Preview glyph: 57% of the tile, stroke 2.4, soft shadow.
        ZaynGlyphIcon(
            kind, Color.Black.copy(alpha = 0.35f),
            size = size * 0.57f, boldStroke = true,
            modifier = Modifier.offset(y = 1.dp),
        )
        ZaynGlyphIcon(
            kind, Color.White,
            size = size * 0.57f, boldStroke = true,
        )
    }
}

/**
 * (v2.1.61 owner pick) Navbar in icon preview design 8
 * "iOS Vibrant" — the preview's own navbar colours (Home
 * orange-red, Search magenta, Downloads teal, Library blue,
 * Settings yellow) in the same vibrant tile material as the
 * Settings menus. One shared mapping so Home/Browse/Account
 * docks cannot drift apart.
 */
@Composable
fun ZaynNavbarIcon(route: String, modifier: Modifier = Modifier) {
    val (glyph, colors) = when (route) {
        "search" -> ZaynGlyph.SEARCH to ZaynTiles.navSearch
        "downloads" -> ZaynGlyph.DOWNLOAD to ZaynTiles.navDownloads
        "library" -> ZaynGlyph.LIBRARY to ZaynTiles.navLibrary
        "settings" -> ZaynGlyph.SLIDERS to ZaynTiles.navSettings
        else -> ZaynGlyph.HOME to ZaynTiles.navHome
    }
    ZaynIconTile(glyph, colors, modifier = modifier, size = 27.dp)
}

/**
 * (v2.1.58 owner pick from preview) Home wordmark with NO
 * background tile: ZAYN in white (near-black on the Light
 * background so it stays readable), PLAY in the selected
 * pink -> red -> orange gradient, both CAPITAL.
 */
@Composable
fun ZaynWordmark(
    fontSize: TextUnit = 21.sp,
    darkBackground: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val playText = buildAnnotatedString {
        withStyle(
            SpanStyle(
                brush = Brush.linearGradient(
                    listOf(Color(0xFFFF4D8D), Color(0xFFFF2D55), Color(0xFFFF7A00)),
                ),
            ),
        ) { append("PLAY") }
    }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "ZAYN",
            color = if (darkBackground) Color.White else Color(0xFF14141C),
            fontSize = fontSize,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.3.sp,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = playText,
            fontSize = fontSize,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.3.sp,
            maxLines = 1,
        )
    }
}

/** Letter tile in the same material (provider/cast/episode badges). */
@Composable
fun ZaynLetterTile(
    letter: String, colors: Pair<Color, Color>,
    modifier: Modifier = Modifier, size: Dp = 32.dp,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(when { size >= 40.dp -> 15.dp; size >= 30.dp -> 11.dp; size >= 26.dp -> 9.dp; else -> 8.dp })
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                8.dp, shape, clip = false,
                ambientColor = colors.second, spotColor = colors.second,
            )
            .clip(shape)
            .background(vibrantBrush(colors), shape)
            .border(1.dp, Color.White.copy(alpha = 0.50f), shape),
        contentAlignment = Alignment.Center,
    ) {
        VibrantGlow()
        content()
    }
}

/**
 * Facebook-style verified badge: blue scalloped seal + white tick,
 * drawn (no emoji/text glyph). Sits beside the profile name.
 */
@Composable
fun ZaynVerifiedBadge(size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val outer = this.size.minDimension / 2f
        val inner = outer * 0.86f
        val seal = Path()
        val points = 24
        for (i in 0 until points) {
            val angle = (i * 2.0 * PI / points) - PI / 2.0
            val r = if (i % 2 == 0) outer else inner
            val x = cx + (r * cos(angle)).toFloat()
            val y = cy + (r * sin(angle)).toFloat()
            if (i == 0) seal.moveTo(x, y) else seal.lineTo(x, y)
        }
        seal.close()
        drawPath(seal, color = ZaynTiles.verifiedBlue)
        val tick = Path().apply {
            moveTo(cx - outer * 0.42f, cy + outer * 0.02f)
            lineTo(cx - outer * 0.13f, cy + outer * 0.34f)
            lineTo(cx + outer * 0.46f, cy - outer * 0.34f)
        }
        drawPath(
            tick, color = Color.White,
            style = Stroke(
                width = outer * 0.24f,
                cap = StrokeCap.Round, join = StrokeJoin.Round,
            ),
        )
    }
}

/**
 * (v2.1.53 owner pick) Logo preview design 14 "White + Red-Gold",
 * exactly as previewed, shared by the Home header and the player
 * watermark so the two can never drift: rounded play badge
 * (1.18em, radius .34em, diagonal #DC2626 -> #D97706, white
 * triangle), "ZAYN" solid white #FFFFFF (near-black #14141C on a
 * light home background, the preview's readability exception),
 * "PLAY" left-to-right gradient #F87171 -> #F59E0B, both CAPITAL,
 * weight 900, letter-spacing .015em, .34em gap between the words.
 */
@Composable
fun ZaynLogo14(
    fontSize: TextUnit,
    darkBackground: Boolean,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
    textShadow: Shadow? = null,
    boldStroke: Boolean = false,
    showBadge: Boolean = true,
) {
    val em = fontSize.value
    val logoText = buildAnnotatedString {
        withStyle(
            SpanStyle(
                color = (if (darkBackground) Color.White else Color(0xFF14141C))
                    .copy(alpha = alpha),
            ),
        ) { append("ZAYN") }
    }
    val playText = buildAnnotatedString {
        withStyle(
            SpanStyle(
                brush = Brush.linearGradient(
                    listOf(
                        Color(0xFFF87171).copy(alpha = alpha),
                        Color(0xFFF59E0B).copy(alpha = alpha),
                    ),
                ),
            ),
        ) { append("PLAY") }
    }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        // (v2.1.55 owner correction) The player watermark shows the
        // name only — no play badge before it.
        if (showBadge) {
            Box(
                modifier = Modifier
                    .size((em * 1.18f).dp)
                    .shadow(4.dp, RoundedCornerShape((em * 0.34f).dp))
                    .clip(RoundedCornerShape((em * 0.34f).dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                Color(0xFFDC2626).copy(alpha = alpha),
                                Color(0xFFD97706).copy(alpha = alpha),
                            ),
                            start = Offset.Zero, end = Offset.Infinite,
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size((em * 0.55f).dp)) {
                    val w = size.width
                    val h = size.height
                    val tri = Path().apply {
                        moveTo(w * 0.30f, h * 0.18f)
                        lineTo(w * 0.82f, h * 0.50f)
                        lineTo(w * 0.30f, h * 0.82f)
                        close()
                    }
                    drawPath(tri, color = Color.White.copy(alpha = alpha))
                }
            }
            Spacer(modifier = Modifier.width((em * 0.34f).dp))
        }
        val baseStyle = TextStyle(
            fontSize = fontSize,
            fontWeight = FontWeight.Black,
            letterSpacing = (em * 0.015f).sp,
            shadow = textShadow,
        )
        Box {
            if (boldStroke) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = logoText,
                        style = baseStyle.copy(
                            drawStyle = Stroke(
                                width = em * 0.08f, join = StrokeJoin.Round,
                            ),
                        ),
                        maxLines = 1, softWrap = false,
                    )
                    Spacer(modifier = Modifier.width((em * 0.34f).dp))
                    Text(
                        text = playText,
                        style = baseStyle.copy(
                            drawStyle = Stroke(
                                width = em * 0.08f, join = StrokeJoin.Round,
                            ),
                        ),
                        maxLines = 1, softWrap = false,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = logoText, style = baseStyle, maxLines = 1, softWrap = false)
                Spacer(modifier = Modifier.width((em * 0.34f).dp))
                Text(text = playText, style = baseStyle, maxLines = 1, softWrap = false)
            }
        }
    }
}
