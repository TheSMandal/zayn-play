package app.netlify.zaynplay.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape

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

// (v2.1.22) Smoky Noir accent. ZaynPlayerRed keeps its name (it is
// referenced by the loading indicator + focus ring) but is now the
// preview's amber accent #fb923c.
internal val ZaynPlayerRed = Color(0xFFFFFFFF) // (v2.1.30 B&W) player accent is white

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
    onAccent = Color(0xFF000000),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFD9D9DE),
    textMuted = Color(0xFFD9D9DE),
    // (v2.1.42 owner pick, preview Design 3 "Smoked Black") Deep
    // smoked-black glass: black 48% fill, white 24% hairline border,
    // white icons/text. Strict black-and-white, no colour anywhere.
    surfaceElevated = Color.Black.copy(alpha = 0.48f),
    surfaceCard = Color.Black.copy(alpha = 0.48f),
    surfacePopover = Color.Black.copy(alpha = 0.48f),
    borderDefault = Color.White.copy(alpha = 0.24f),
    danger = Color(0xFFFFFFFF),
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
            onPrimary = Color(0xFF000000),
            background = Color(0xFF000000),
            surface = Color.Black.copy(alpha = 0.48f),
            onSurface = Color(0xFFFFFFFF),
        ),
        content = content,
    )
}

/** (gradient look) Accent brush: subtle white -> light-grey B&W
 *  gradient (dark player, black text/icons on top). Used by the
 *  seekbar active track, selected chips/buttons and level bars. */
private val accentBrushCached: Brush = Brush.linearGradient(
    colors = listOf(Color(0xFFFFFFFF), Color(0xFFD9D9D9)),
)
internal fun PlayerTokens.accentBrush(): Brush = accentBrushCached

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

/** (gradient look) Selected row/chip wash inside a panel. */
private val selectedBrushCached: Brush = Brush.linearGradient(
    colors = listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.10f)),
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
    Box(
        modifier = modifier
            .size(buttonSize)
            .clip(CircleShape)
            // (gradient look) Charcoal gradient circle; a fully
            // transparent container stays transparent (toolbar).
            .background(
                if (containerColor == Color.Transparent) {
                    Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))
                } else {
                    // (v2.1.42 Smoked Black) black 48% glass.
                    ZaynPlayerTokens.glassBrush()
                },
            )
            .then(
                if (containerColor == Color.Transparent) {
                    Modifier
                } else {
                    Modifier.border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                },
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** Nuvio's appIconPainter replacements: the custom vector icons Nuvio
 *  draws for play/pause/subtitles/audio/source/episodes/aspect. Zayn uses
 *  Material extended icons for the same slots (see PlayerControls.kt). */
internal object PlayerIcons {
    val play = androidx.compose.material.icons.Icons.Outlined.PlayArrow
    val pause = androidx.compose.material.icons.Icons.Outlined.Pause
    val subtitles = androidx.compose.material.icons.Icons.Outlined.ClosedCaption
    val audio = androidx.compose.material.icons.Icons.Outlined.Audiotrack
    val source = androidx.compose.material.icons.Icons.Outlined.Dns
    val episodes = androidx.compose.material.icons.Icons.Outlined.Movie
    val aspectRatio = androidx.compose.material.icons.Icons.Outlined.AspectRatio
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
