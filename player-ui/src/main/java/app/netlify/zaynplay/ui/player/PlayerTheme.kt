package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (Phase 5B native Player) Theme + shared bits, standing in for Nuvio's
 * core/ui theme (Tokens.kt / ThemeColors.kt / AppIconPainter.kt /
 * LoadingIndicator.kt / Components.kt NuvioBackButton / Gradients.kt
 * gradientMask). Nuvio's accent is a user-pickable palette (ThemeColors:
 * Gold/Jade/RoseGold/…); Zayn has one brand colour, so the player uses
 * Zayn red #FF5147 — the same red as the ZAYN PLAY watermark's PLAY half
 * (zaynplay-app.html .v-watermark span). Panel surfaces/typography follow
 * Nuvio's dark player panels (background #0D0D0D, elevated #1A1A1A, card
 * #242424, text #F5F7F8). Typography is Material3 defaults — Nuvio's
 * nuvioTypeScale is a custom scale tied to its font files, which Zayn
 * does not ship; the sizes the player sets explicitly (metrics) are
 * verbatim.
 *
 * (v2.1.22) SMOKY NOIR — preview phone 7 (Player): the player is
 * re-coloured to the Smoky tokens ONLY (accent #fb923c, on-accent
 * #1c0a00, text #f5f5f4 / #b8b8c4, glass surfaces white .06/.10 on
 * #0a0a0f, border white .14). NO other player file is touched:
 * PlayerControls.kt / PlayerOverlays.kt / PlayerTimeline.kt read
 * MaterialTheme.colorScheme.primary / ZaynPlayerTokens, so this
 * change re-colours the timeline accent, loading indicator and
 * focus ring; the control shells keep their black-alpha scrims,
 * which are already the glass look. The preview's mock video
 * gradient is NOT drawn — the video area is real video.
 * NOTE: this file is in the Phase-6 gate's hash-locked set
 * (player-files-unchanged-except-4), so the gate will report 86/1
 * for v2.1.22 — an intentional, user-directed restyle, not a
 * regression; the baseline is NOT rewritten to hide it.
 */

// (v2.1.52) Settings-hub parity: the player accent is the exact
// Settings playback tile (ZaynTiles.playback). Panel/chrome
// backgrounds stay smoked black (the B&W Dark surface over video);
// only icon tiles, chips, the seek/level accent and selected rows
// carry the shared colourful tile gradients. ZaynPlayerRed keeps
// its name for the loading indicator + focus ring call sites.
internal val ZaynPlayerRed = ZaynTiles.playback.second

internal data class PlayerTokens(
    val accent: Color,
    val onAccent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val surfaceElevated: Color,
    val surfaceCard: Color,
    val surfacePopover: Color,
    val borderDefault: Color,
    val danger: Color,
    val focusRing: Color,
    val background: Color,
)

internal val ZaynPlayerTokens = PlayerTokens(
    accent = ZaynPlayerRed,
    onAccent = Color.White,
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFD9D9DE),
    textMuted = Color(0xFFD9D9DE),
    // (v2.1.42 owner pick, preview Design 3 "Smoked Black") Deep
    // smoked-black glass: black 48% fill, white 24% hairline border,
    // white icons/text. (v2.1.52) Surfaces stay smoked black; the
    // buttons/rows on them wear Settings tile colours.
    surfaceElevated = Color.Black.copy(alpha = 0.48f),
    surfaceCard = Color.Black.copy(alpha = 0.48f),
    surfacePopover = Color.Black.copy(alpha = 0.48f),
    borderDefault = Color.White.copy(alpha = 0.24f),
    danger = ZaynTiles.playback.second,
    focusRing = ZaynPlayerRed,
    background = Color(0xFF000000),
)

internal val PlayerRadiusXl = 16.dp
internal val PlayerBorderThin = 1.dp
internal val PlayerIconLg = 24.dp
internal val PlayerIconMd = 20.dp
internal val PlayerIconXl = 32.dp
internal val PlayerIconXxl = 40.dp

@Composable
internal fun PlayerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = ZaynPlayerRed,
            onPrimary = Color.White,
            background = Color(0xFF000000),
            surface = Color.Black.copy(alpha = 0.48f),
            onSurface = Color(0xFFFFFFFF),
        ),
        content = content,
    )
}

/** (v2.1.52) Accent brush = exact Settings playback tile gradient.
 *  Used by the seekbar active track and level bars (white on top). */
private val accentBrushCached: Brush = Brush.linearGradient(
    colors = listOf(ZaynTiles.playback.first, ZaynTiles.playback.second),
    start = Offset.Zero, end = Offset.Infinite,
)
internal fun PlayerTokens.accentBrush(): Brush = accentBrushCached

/** Settings tile gradient for a player icon tile / chip. */
internal fun playerTileBrush(colors: Pair<Color, Color>): Brush = Brush.linearGradient(
    colors = listOf(colors.first, colors.second),
    start = Offset.Zero, end = Offset.Infinite,
)

/**
 * Paint a chrome button as a Settings icon tile: exact tile
 * gradient + the tile's white specular rim. Size, position and
 * click handling stay the caller's — colour only.
 */
internal fun Modifier.playerTile(
    colors: Pair<Color, Color>,
    shape: RoundedCornerShape,
): Modifier = this
    .background(playerTileBrush(colors), shape)
    .border(1.dp, Color.White.copy(alpha = 0.38f), shape)

/** One exact Settings tile colour per bottom-row action, matching
 *  the Settings hub rows they mirror (subtitles/audio = language,
 *  quality = media, episodes/chapters = providers/backup…). */
internal fun playerActionTileColors(id: String): Pair<Color, Color> = when (id) {
    "next", "speed" -> ZaynTiles.playback
    "subtitles", "audio" -> ZaynTiles.language
    "quality" -> ZaynTiles.media
    "chapters" -> ZaynTiles.backup
    "episodes" -> ZaynTiles.providers
    "resize" -> ZaynTiles.general
    "external" -> ZaynTiles.providers
    "info" -> ZaynTiles.about
    "submitIntro" -> ZaynTiles.media
    else -> ZaynTiles.general
}

/** (v2.1.42 Smoked Black) Panel/popup surface: smoked-black glass
 *  gradient (near-black top edge catching a little light, pure black
 *  below), white text fully readable over video. The alpha argument
 *  scales the smoke exactly as callers already expect. */
private val panelBrushCache = java.util.concurrent.ConcurrentHashMap<Float, Brush>()
internal fun PlayerTokens.panelBrush(alpha: Float = 1f): Brush =
    panelBrushCache.getOrPut(alpha) {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF141414).copy(alpha = alpha),
                Color(0xFF000000).copy(alpha = alpha),
            ),
        )
    }

/** (v2.1.42 Smoked Black) Button/chip/HUD glass: the preview's
 *  black 48% smoked fill. */
private val glassBrushCached: Brush = Brush.linearGradient(
    colors = listOf(Color.Black.copy(alpha = 0.48f), Color.Black.copy(alpha = 0.42f)),
)
internal fun PlayerTokens.glassBrush(): Brush = glassBrushCached

/** (v2.1.52) Selected row/chip wash: playback tile colours at
 *  smoked-glass alpha, so white text stays readable over video. */
private val selectedBrushCached: Brush = Brush.linearGradient(
    colors = listOf(
        ZaynTiles.playback.first.copy(alpha = 0.42f),
        ZaynTiles.playback.second.copy(alpha = 0.30f),
    ),
    start = Offset.Zero, end = Offset.Infinite,
)
internal fun PlayerTokens.selectedBrush(): Brush = selectedBrushCached

/**
 * Nuvio's gradientMask (core/ui/Gradients.kt): draws the content, then
 * masks it with the brush (SrcIn) so a track/thumb takes the accent
 * gradient. Used by the legacy seek bar's active track.
 */
internal fun Modifier.gradientMask(brush: Brush): Modifier = this.drawWithContent {
    drawContent()
    drawRect(brush = brush, blendMode = androidx.compose.ui.graphics.BlendMode.SrcIn)
}

/** Nuvio's NuvioLoadingIndicator: an accent-coloured circular spinner. */
@Composable
internal fun PlayerLoadingIndicator(modifier: Modifier = Modifier) {
    CircularProgressIndicator(
        modifier = modifier,
        color = ZaynPlayerRed,
        strokeWidth = 3.dp,
    )
}

/** Nuvio's NuvioBackButton: a circular back chevron. */
@Composable
internal fun PlayerBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Black.copy(alpha = 0.35f),
    contentColor: Color = Color.White,
    buttonSize: Dp = 48.dp,
    iconSize: Dp = 24.dp,
    contentDescription: String = PlayerStrings.CLOSE_PLAYER,
) {
    // (v2.1.52) Back = Settings about tile (rounded-square tile
    // material, same size); a fully transparent container stays
    // transparent (toolbar).
    val tileShape = RoundedCornerShape(buttonSize * 0.31f)
    Box(
        modifier = modifier
            .size(buttonSize)
            .clip(tileShape)
            .then(
                if (containerColor == Color.Transparent) {
                    Modifier
                } else {
                    Modifier.playerTile(ZaynTiles.about, tileShape)
                },
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = PlayerIcons.back,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * (v2.1.43 owner pick, preview Design 3 "Smoked Black") The exact
 * preview icon set: the same 24x24 SVG geometry, stroke widths, round
 * caps/joins and filled shapes the owner tapped through in
 * zayn-play-player-glass-preview — NOT Material icons. CC / HD / "10"
 * lettering is drawn as stroke paths (ImageVector has no text), and
 * the Resize-Fill grey lines are even-odd slots so they read as the
 * preview's cut lines on both the smoked and white-active button.
 */
private fun previewVector(
    name: String,
    fillPaths: List<String> = emptyList(),
    strokePaths: List<String> = emptyList(),
    strokeWidth: Float = 2f,
    evenOddFillPaths: List<String> = emptyList(),
): ImageVector {
    val builder = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    fillPaths.forEach { data ->
        builder.addPath(
            pathData = PathParser().parsePathString(data).toNodes(),
            fill = SolidColor(Color.Black),
        )
    }
    evenOddFillPaths.forEach { data ->
        builder.addPath(
            pathData = PathParser().parsePathString(data).toNodes(),
            pathFillType = PathFillType.EvenOdd,
            fill = SolidColor(Color.Black),
        )
    }
    strokePaths.forEach { data ->
        builder.addPath(
            pathData = PathParser().parsePathString(data).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    return builder.build()
}

internal object PlayerIcons {
    val lock by lazy {
        previewVector(
            "preview-lock",
            fillPaths = listOf("M10.4 15.5a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0"),
            strokePaths = listOf(
                "M7 10.5h10a2.5 2.5 0 0 1 2.5 2.5v5a2.5 2.5 0 0 1 -2.5 2.5H7a2.5 2.5 0 0 1 -2.5-2.5v-5A2.5 2.5 0 0 1 7 10.5z",
                "M8 10.5V7.5a4 4 0 0 1 8 0v3",
            ),
        )
    }
    val unlock by lazy {
        previewVector(
            "preview-unlock",
            fillPaths = listOf("M10.4 15.5a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0"),
            strokePaths = listOf(
                "M7 10.5h10a2.5 2.5 0 0 1 2.5 2.5v5a2.5 2.5 0 0 1 -2.5 2.5H7a2.5 2.5 0 0 1 -2.5-2.5v-5A2.5 2.5 0 0 1 7 10.5z",
                "M8 10.5V7.5a4 4 0 0 1 7.8-1.2",
            ),
        )
    }
    val back by lazy {
        previewVector("preview-back", strokePaths = listOf("M15 5l-7 7 7 7"), strokeWidth = 2.4f)
    }
    val play by lazy {
        previewVector(
            "preview-play",
            fillPaths = listOf("M8 5.2v13.6c0 .8.9 1.3 1.6.9l10-6.8c.6-.4.6-1.4 0 -1.8l-10-6.8c-.7-.4-1.6.1 -1.6.9z"),
        )
    }
    val pause by lazy {
        previewVector(
            "preview-pause",
            fillPaths = listOf(
                "M6 5h4.2v14H6z",
                "M13.8 5H18v14h-4.2z",
            ),
        )
    }
    val rew10 by lazy {
        previewVector(
            "preview-rew10",
            strokePaths = listOf(
                "M4.5 9a8 8 0 1 1-.6 5",
                "M4 4v5h5",
                "M9.2 9.8l1.1-.8v5.5",
                "M14.8 9.8a1.9 2.7 0 1 0 .1 5.4a1.9 2.7 0 1 0 -.1 -5.4",
            ),
        )
    }
    val fwd10 by lazy {
        previewVector(
            "preview-fwd10",
            strokePaths = listOf(
                "M19.5 9a8 8 0 1 0 .6 5",
                "M20 4v5h-5",
                "M9.2 9.8l1.1-.8v5.5",
                "M14.8 9.8a1.9 2.7 0 1 0 .1 5.4a1.9 2.7 0 1 0 -.1 -5.4",
            ),
        )
    }
    val next by lazy {
        previewVector(
            "preview-next",
            fillPaths = listOf(
                "M6 5.8v12.4c0 .7.8 1.2 1.4.8l8-6.2c.5-.4.5-1.2 0 -1.6l-8-6.2c-.6-.4-1.4.1 -1.4.8z",
                "M17 5h2.6v14H17z",
            ),
        )
    }
    val subtitles by lazy {
        previewVector(
            "preview-cc",
            strokePaths = listOf(
                "M6 5.5h12a3 3 0 0 1 3 3v7a3 3 0 0 1 -3 3H6a3 3 0 0 1 -3-3v-7a3 3 0 0 1 3-3z",
                "M10.3 9.5a2.5 2.5 0 1 0 0 5",
                "M17.3 9.5a2.5 2.5 0 1 0 0 5",
            ),
            strokeWidth = 1.9f,
        )
    }
    val audio by lazy {
        previewVector(
            "preview-audio",
            strokePaths = listOf(
                "M9 18.5V6l10-2v11.5",
                "M3.7 18.5a2.8 2.8 0 1 0 5.6 0a2.8 2.8 0 1 0 -5.6 0",
                "M13.7 15.5a2.8 2.8 0 1 0 5.6 0a2.8 2.8 0 1 0 -5.6 0",
            ),
        )
    }
    val quality by lazy {
        previewVector(
            "preview-hd",
            strokePaths = listOf(
                "M6 5.5h12a3 3 0 0 1 3 3v7a3 3 0 0 1 -3 3H6a3 3 0 0 1 -3-3v-7a3 3 0 0 1 3-3z",
                "M7 9v6M10.5 9v6M7 12h3.5",
                "M13.5 9v6M13.5 9h1.8a3 3 0 0 1 0 6h-1.8",
            ),
            strokeWidth = 1.9f,
        )
    }
    val episodes by lazy {
        previewVector(
            "preview-eps",
            strokePaths = listOf("M4 6.5h16M4 12h16M4 17.5h10"),
        )
    }
    val speed by lazy {
        previewVector(
            "preview-speed",
            fillPaths = listOf("M10.4 14.5a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0"),
            strokePaths = listOf(
                "M4.5 19a9 9 0 1 1 15 0",
                "M12 14.5l4-5",
            ),
        )
    }
    val resizeFit by lazy {
        previewVector(
            "preview-resize-fit",
            fillPaths = listOf("M7.5 9h9v6h-9z"),
            strokePaths = listOf("M5.5 5h13a2.5 2.5 0 0 1 2.5 2.5v9a2.5 2.5 0 0 1 -2.5 2.5h-13A2.5 2.5 0 0 1 3 16.5v-9A2.5 2.5 0 0 1 5.5 5z"),
        )
    }
    val resizeFill by lazy {
        previewVector(
            "preview-resize-fill",
            evenOddFillPaths = listOf(
                "M5.5 5h13a2.5 2.5 0 0 1 2.5 2.5v9a2.5 2.5 0 0 1 -2.5 2.5h-13A2.5 2.5 0 0 1 3 16.5v-9A2.5 2.5 0 0 1 5.5 5z M8.5 8.7h7v1.6h-7z M8.5 13.7h7v1.6h-7z",
            ),
        )
    }
    val resizeZoom by lazy {
        // (v2.1.43 owner order) Clean corner brackets only — the old
        // magnifier / busy diagonal-arrows glyph did not match the
        // other stroke icons (CC / HD / External). Same 24x24 grid,
        // round caps and stroke weight as its neighbours.
        previewVector(
            "preview-resize-zoom",
            strokePaths = listOf(
                "M9 4.5H6.2A1.7 1.7 0 0 0 4.5 6.2V9",
                "M15 4.5h2.8a1.7 1.7 0 0 1 1.7 1.7V9",
                "M9 19.5H6.2a1.7 1.7 0 0 1 -1.7-1.7V15",
                "M15 19.5h2.8a1.7 1.7 0 0 0 1.7-1.7V15",
            ),
            strokeWidth = 2.1f,
        )
    }
    val resizeStretch by lazy {
        previewVector(
            "preview-resize-stretch",
            strokePaths = listOf(
                "M3 12h18M3 12l4-4M3 12l4 4M21 12l-4-4M21 12l-4 4",
                "M12 5v2.5M12 10.75v2.5M12 16.5V19",
            ),
            strokeWidth = 2.1f,
        )
    }
    val pip by lazy {
        previewVector(
            "preview-pip",
            fillPaths = listOf("M12.5 12h6v4.6h-6z"),
            strokePaths = listOf("M6 5h12a3 3 0 0 1 3 3v8a3 3 0 0 1 -3 3H6a3 3 0 0 1 -3-3V8a3 3 0 0 1 3-3z"),
        )
    }
    val external by lazy {
        previewVector(
            "preview-external",
            strokePaths = listOf(
                "M5 5h9M5 5v14h14v-9",
                "M13 5h6v6M19 5l-7 7",
            ),
        )
    }
    val info by lazy {
        previewVector(
            "preview-info",
            fillPaths = listOf("M10.6 7.8a1.4 1.4 0 1 0 2.8 0a1.4 1.4 0 1 0 -2.8 0"),
            strokePaths = listOf(
                "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0",
                "M12 11v5.5",
            ),
        )
    }
    val sun by lazy {
        previewVector(
            "preview-sun",
            strokePaths = listOf(
                "M7.8 12a4.2 4.2 0 1 0 8.4 0a4.2 4.2 0 1 0 -8.4 0",
                "M12 2.8v2.4M12 18.8v2.4M2.8 12h2.4M18.8 12h2.4" +
                    "M5.2 5.2l1.7 1.7M17.1 17.1l1.7 1.7M18.8 5.2l-1.7 1.7M6.9 17.1l-1.7 1.7",
            ),
        )
    }
    val volume by lazy {
        previewVector(
            "preview-volume",
            fillPaths = listOf("M4 9.5v5h3.5L12 18.5v-13L7.5 9.5H4z"),
            strokePaths = listOf("M15.5 9.5a3.6 3.6 0 0 1 0 5M18 7a7 7 0 0 1 0 10"),
        )
    }
    val volumeMuted by lazy {
        previewVector(
            "preview-volume-muted",
            fillPaths = listOf("M4 9.5v5h3.5L12 18.5v-13L7.5 9.5H4z"),
            strokePaths = listOf("M15.5 9.5l5 5M20.5 9.5l-5 5"),
        )
    }
    val check by lazy {
        previewVector(
            "preview-check",
            strokePaths = listOf("M4.5 12.5l5 5 10-11"),
            strokeWidth = 2.6f,
        )
    }
    val close by lazy {
        previewVector(
            "preview-close",
            strokePaths = listOf("M6 6l12 12M18 6L6 18"),
            strokeWidth = 2.2f,
        )
    }
    val add by lazy {
        previewVector("preview-add", strokePaths = listOf("M12 5v14M5 12h14"), strokeWidth = 2.2f)
    }
    val remove by lazy {
        previewVector("preview-remove", strokePaths = listOf("M5 12h14"), strokeWidth = 2.2f)
    }
    val source by lazy {
        previewVector(
            "preview-source",
            fillPaths = listOf(
                "M6.4 7.5a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0 -2.2 0",
                "M6.4 16.5a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0 -2.2 0",
            ),
            strokePaths = listOf("M3.5 4.5h17v7h-17z", "M3.5 12.5h17v7h-17z"),
        )
    }
    // Legacy aliases kept for existing call sites.
    val aspectRatio get() = resizeFit
}

/**
 * Nuvio's languageLabelForCode (core/i18n): a display name for an
 * ISO 639 code. Zayn covers the languages its providers actually return;
 * anything else falls back to the upper-cased code (never blank).
 */
internal fun languageLabelForCode(code: String?): String {
    // (v2.1.29 null-fix) JSON null used to arrive here as the literal
    // string "null" (framework org.json optString) and render as
    // "NULL"; blank/"und" likewise mean unknown, never a language.
    val normalized = code?.trim()?.lowercase()
        ?.substringBefore('-')?.substringBefore('_')
        ?.takeIf { it.isNotBlank() && it != "null" && it != "und" }
        ?: return PlayerStrings.UNKNOWN
    return when (normalized) {
        "en", "eng" -> "English"
        "hi", "hin" -> "Hindi"
        "bn", "ben" -> "Bengali"
        "es", "spa" -> "Spanish"
        "fr", "fra", "fre" -> "French"
        "de", "deu", "ger" -> "German"
        "it", "ita" -> "Italian"
        "pt", "por" -> "Portuguese"
        "ru", "rus" -> "Russian"
        "ja", "jpn" -> "Japanese"
        "ko", "kor" -> "Korean"
        "zh", "zho", "chi" -> "Chinese"
        "ar", "ara" -> "Arabic"
        "ta", "tam" -> "Tamil"
        "te", "tel" -> "Telugu"
        "ml", "mal" -> "Malayalam"
        "mr", "mar" -> "Marathi"
        "pa", "pan" -> "Punjabi"
        "gu", "guj" -> "Gujarati"
        "ur", "urd" -> "Urdu"
        "kn", "kan" -> "Kannada"
        "or", "ori" -> "Odia"
        "as", "asm" -> "Assamese"
        "nl", "nld", "dut" -> "Dutch"
        "sv", "swe" -> "Swedish"
        "da", "dan" -> "Danish"
        "fi", "fin" -> "Finnish"
        "no", "nb", "nor", "nob" -> "Norwegian"
        "pl", "pol" -> "Polish"
        "tr", "tur" -> "Turkish"
        "th", "tha" -> "Thai"
        "vi", "vie" -> "Vietnamese"
        "id", "ind" -> "Indonesian"
        "ms", "msa", "may" -> "Malay"
        "uk", "ukr" -> "Ukrainian"
        "cs", "ces", "cze" -> "Czech"
        "el", "ell", "gre" -> "Greek"
        "he", "heb" -> "Hebrew"
        "fa", "fas", "per" -> "Persian"
        // Some providers send the full language name as the "code"
        // ("Hindi", "English") — that IS the real name, show it.
        else -> if (normalized.length > 3 && normalized.all { it.isLetter() || it == ' ' }) {
            normalized.replaceFirstChar { it.uppercaseChar() }
        } else {
            normalized.uppercase()
        }
    }
}

/** Nuvio's normalizeLanguageCode (core/i18n), trimmed: lower-case + trim,
 *  "und"/blank -> null. */
internal fun normalizeLanguageCode(code: String?): String? {
    val normalized = code?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    return if (normalized == "und" || normalized == "null") null else normalized
}

/** Nuvio's localizedEpisodeTitle: returns the episode title as-is in Zayn
 *  (Nuvio's version localises "Episode N"-style titles; Zayn has no such
 *  catalogue, so the title passes through unchanged). */
internal fun localizedEpisodeTitle(title: String?, episodeNumber: Int?): String? = title

/** Nuvio's clickableIncludingFlingStop: a click that also stops a fling.
 *  Zayn's rails never fling (LazyColumn rows), so a plain clickable is
 *  the equivalent here. */
internal fun Modifier.clickableIncludingFlingStop(onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)
