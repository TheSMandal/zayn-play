package app.netlify.zaynplay.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ColorFilter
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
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
    // (v2.1.61 owner pick) Icon preview design 1 "iOS Classic":
    // exact preview c1 (top) -> c2 (bottom) pairs, vertical
    // gradient, no third stop.
    val profiles = Color(0xFFC084FC) to Color(0xFF7C3AED)
    val general = Color(0xFF9DB2CC) to Color(0xFF54637C)
    val providers = Color(0xFF2FD8C4) to Color(0xFF0D9488)
    val playback = Color(0xFFFB7D92) to Color(0xFFEF2440)
    val media = Color(0xFFFFC24D) to Color(0xFFF97316)
    val language = Color(0xFF4FC3F7) to Color(0xFF2563EB)
    val update = Color(0xFF5BE584) to Color(0xFF16A34A)
    val backup = Color(0xFF8B8BF5) to Color(0xFF4F46E5)
    val about = Color(0xFFD9D9D9) to Color(0xFF8A8A8A)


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
    PLAY, FILM, EYE, GLOBE, INFO, USERS, MOON, SUN, AUTO, UPDATE,
    BACKUP, CHECK, STAR, HEART, PLUS, X, BELL, LOCK, MAIL,
    PHONE, CALENDAR, LIST, CLOCK, SHARE, TRASH, EDIT, SERVER, CHEVRON_RIGHT, WIFI,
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
    // (v2.4.1 owner: System theme) Half-filled circle — half
    // Dark, half Light — same path pattern as MOON/SUN above.
    ZaynGlyph.AUTO -> GlyphPath(
        stroke = "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0z",
        fill = "M12 3.5a8.5 8.5 0 0 1 0 17z",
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
    ZaynGlyph.WIFI -> GlyphPath(
        // Feather "wifi".
        stroke = "M5 12.55a11 11 0 0 1 14.08 0 M1.42 9a16 16 0 0 1 21.16 0 " +
            "M8.53 16.11a6 6 0 0 1 6.95 0 M12 20h.01",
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
    strokeWidth: Float? = null,
) {
    val vector = remember(kind, color, boldStroke, strokeWidth) {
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
                strokeLineWidth = strokeWidth ?: if (boldStroke) 2.4f else glyph.strokeWidth,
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
 * (v2.1.61) Design 1 "iOS Classic" tile material, shared by
 * every icon tile in the app: vertical gradient c1 -> c2,
 * inset top highlight white 45%, coloured shadow c2 at 35%.
 * No gloss, no border, no saturation.
 */
private fun classicBrush(colors: Pair<Color, Color>): Brush =
    Brush.verticalGradient(listOf(colors.first, colors.second))

@Composable
private fun ClassicTopHighlight() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.45f)),
    )
}

/** The Settings-hub icon tile, shared verbatim by every page. */
@Composable
fun ZaynIconTile(
    kind: ZaynGlyph, colors: Pair<Color, Color>,
    modifier: Modifier = Modifier, size: Dp = 32.dp,
) {
    val shape = RoundedCornerShape(when { size >= 40.dp -> 15.dp; size >= 36.dp -> 13.dp; size >= 30.dp -> 11.dp; size >= 26.dp -> 9.dp; else -> 8.dp })
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                6.dp, shape, clip = false,
                ambientColor = colors.second.copy(alpha = 0.35f),
                spotColor = colors.second.copy(alpha = 0.35f),
            )
            .clip(shape)
            .background(classicBrush(colors), shape),
        contentAlignment = Alignment.Center,
    ) {
        Box(modifier = Modifier.align(Alignment.TopCenter)) {
            ClassicTopHighlight()
        }
        // Preview glyph: 55% of the tile, stroke 2.2, soft shadow.
        ZaynGlyphIcon(
            kind, Color.Black.copy(alpha = 0.20f),
            size = size * 0.55f, strokeWidth = 2.2f,
            modifier = Modifier.offset(y = 1.dp),
        )
        ZaynGlyphIcon(
            kind, Color.White,
            size = size * 0.55f, strokeWidth = 2.2f,
        )
    }
}

/**
 * (v2.2.2 owner pick) Navbar Design 8 "Outline Glass" icons —
 * the preview's exact outline paths (24 grid, stroke 1.9, round
 * caps/joins), 21dp, coloured by the tab state. One shared
 * mapping so Home/Browse/Account docks cannot drift apart.
 */
@Composable
fun ZaynNavbarIcon(route: String, modifier: Modifier = Modifier, color: () -> Color) {
    val pathData = when (route) {
        "search" -> "M4 11a7 7 0 1 0 14 0a7 7 0 1 0-14 0z M20.5 20.5l-4.6-4.6"
        "downloads" -> "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0z M12 7v7 M8.5 11L12 14.5L15.5 11"
        "library" -> "M12 6c-1.8-1.4-4-2-8-2v14c4 0 6.2.6 8 2 1.8-1.4 4-2 8-2V4c-4 0-6.2.6-8 2Z M12 6v14"
        "settings" -> "M4 7h9 M17 7h3 M4 12h3 M11 12h9 M4 17h11 M19 17h1 " +
            "M12.8 7a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z " +
            "M6.8 12a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z " +
            "M14.8 17a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z"
        else -> "M3 10.5L12 3l9 7.5 M5 9.5V21h14V9.5 M9.5 21v-6h5v6"
    }
    // (v2.6.5 perf) Vector built ONCE per route: colour used to be a
    // remember key + baked into the stroke, so the 300 ms tab-colour
    // animation re-parsed the SVG path on every frame. The stroke is
    // black now and the animated colour is applied as a tint in the
    // draw phase (SrcIn — pixel-identical for these opaque colours),
    // so a colour change invalidates only the draw, never composition.
    val vector = remember(route) {
        ImageVector.Builder(
            name = "nav8-$route",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = PathParser().parsePathString(pathData).toNodes(),
            pathFillType = PathFillType.NonZero,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
    }
    val painter = rememberVectorPainter(image = vector)
    Box(
        modifier = modifier.size(21.dp).drawWithContent {
            with(painter) { draw(size, colorFilter = ColorFilter.tint(color())) }
        },
    )
}

/**
 * (v2.1.63 owner correction) The one PLAY gradient, shared by
 * the Home wordmark and the player watermark so the two can
 * never drift: logo design 28 teal -> blue (owner pick
 * 2026-12-18, matches the new logo mark).
 */
val ZaynPlayGradientColors = listOf(
    Color(0xFF00D6A4), Color(0xFF00C2A8), Color(0xFF0A5CFF),
)

/**
 * (owner pick) "Cinzel Luxury" wordmark: Cinzel Bold (700) and
 * Black (900), bundled in-app (res/font) so the wordmark paints
 * in its real typeface on the first frame with no download.
 * Cinzel is SIL OFL 1.1 (Google Fonts). Used by the Home
 * wordmark and the player watermark only; both render in Black.
 */
// (final-opt) Cinzel Bold removed: both wordmark surfaces request
// FontWeight.Black, so the Bold entry was never selected for
// rendering; Black alone renders byte-identically.
val ZaynWordmarkFontFamily = FontFamily(
    Font(app.netlify.zaynplay.homeui.R.font.cinzel_black, FontWeight.Black),
)

/**
 * (v2.1.58 owner pick from preview) Home wordmark with NO
 * background tile: ZAYN in white (near-black on the Light
 * background so it stays readable), PLAY in the logo design 28
 * teal -> blue gradient, both CAPITAL.
 */
@Composable
fun ZaynWordmark(
    fontSize: TextUnit = 23.sp,
    darkBackground: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val playText = buildAnnotatedString {
        withStyle(
            SpanStyle(
                brush = Brush.linearGradient(ZaynPlayGradientColors),
            ),
        ) { append("PLAY") }
    }
    // (v2.2.9 owner: gap under ZAYN PLAY too big) Cinzel's
    // natural line box is 1.348em, much taller than its caps
    // (0.70em), with empty space below the glyphs. Pin
    // lineHeight to the font size and trim the font padding
    // so the provider row sits close under the wordmark at
    // any wordmark size. Tight luxury tracking: -0.02em.
    val wordmarkStyle = TextStyle(
        fontSize = fontSize,
        fontFamily = ZaynWordmarkFontFamily,
        fontWeight = FontWeight.Black,
        letterSpacing = (fontSize.value * -0.02f).sp,
        lineHeight = fontSize,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.Both,
        ),
    )
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "ZAYN",
            color = if (darkBackground) Color.White else Color(0xFF1A1A1A),
            style = wordmarkStyle,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = playText,
            style = wordmarkStyle,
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
    val shape = RoundedCornerShape(when { size >= 40.dp -> 15.dp; size >= 36.dp -> 13.dp; size >= 30.dp -> 11.dp; size >= 26.dp -> 9.dp; else -> 8.dp })
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                6.dp, shape, clip = false,
                ambientColor = colors.second.copy(alpha = 0.35f),
                spotColor = colors.second.copy(alpha = 0.35f),
            )
            .clip(shape)
            .background(classicBrush(colors), shape),
        contentAlignment = Alignment.Center,
    ) {
        Box(modifier = Modifier.align(Alignment.TopCenter)) {
            ClassicTopHighlight()
        }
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
 * Player watermark wordmark. (v2.1.63 owner correction) Same
 * colours and Cinzel Luxury typeface as the Home header
 * wordmark: "ZAYN" solid white #FFFFFF, "PLAY" in the shared
 * logo design 28 teal -> blue gradient
 * [ZaynPlayGradientColors] (#00D6A4 -> #00C2A8 -> #0A5CFF),
 * both CAPITAL, Cinzel Black weight 900, tight letter-spacing
 * -0.02em, .34em gap between the words. The optional badge
 * (unused by the watermark since v2.1.55) keeps its
 * design-14 colours.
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
                color = (if (darkBackground) Color.White else Color(0xFF1A1A1A))
                    .copy(alpha = alpha),
            ),
        ) { append("ZAYN") }
    }
    val playText = buildAnnotatedString {
        withStyle(
            SpanStyle(
                brush = Brush.linearGradient(
                    ZaynPlayGradientColors.map { it.copy(alpha = alpha) },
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
            fontFamily = ZaynWordmarkFontFamily,
            fontWeight = FontWeight.Black,
            letterSpacing = (fontSize.value * -0.02f).sp,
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
