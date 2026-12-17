package app.netlify.zaynplay.ui.providers

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import app.netlify.zaynplay.ui.home.GlassSpring
import app.netlify.zaynplay.ui.home.GlassThemes
import app.netlify.zaynplay.ui.home.glassBrush
import app.netlify.zaynplay.ui.home.glassSurface
import app.netlify.zaynplay.ui.home.inkSurface
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * (Phase 4) Shared Providers UI tokens + rows.
 * (v2.1.25 Fix 3 extended) SMOKY NOIR restyle — the Providers palette
 * is the Smoky tokens, verbatim from the Settings hub reference
 * (account-ui SmokyNoir.kt / smokyAccountPalette, and home-ui
 * HomeScreen.kt LightPalette for the light-mode reds):
 *  dark: base #0a0a0f, glass card rgba(255,255,255,.06), ink #f5f5f4,
 *    muted #b8b8c4, line rgba(255,255,255,.14), accent amber #fb923c,
 *    active gradient #ff2d20 -> #ff7a18.
 *  light: no Smoky light spec exists (the preview is dark-only), so
 *    light keeps the existing standard structure (soft light-grey bg,
 *    white cards) with the Smoky red family instead of green:
 *    accent/success #e8261c (solid red — the Smoky CTA red, same as
 *    Home's light amber), gradient #e8261c -> #ff7a1a (Home light).
 * The old GREEN accent (#22b05a / #4ade80 / #0a7a3a) is gone from both
 * modes — no green remains in the Providers screens. The `success`
 * field (was `green`) is the passed-test line colour, now the Smoky
 * accent (amber dark / solid red light).
 * Glass card radii are KEPT per the owner's rule (18dp radius + 1px
 * line border, the Smoky card — Compose has no backdrop blur, so the
 * Glass look is the 18dp radius + translucent surface; do NOT revert
 * to plain 14dp).
 */
data class ProvidersPalette(
    val bg: Color,
    val card: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val accentText: Color,
    val danger: Color,
    val success: Color,
    val border: Color,
    val gradient1: Color,
    val gradient2: Color,
    // (v2.1.30 B&W) Text/icon colour ON the accent/gradient.
    val onAccent: Color = Color(0xFF0A0A0B),
    // (Gradient look) Which preview token set the brushes use.
    val dark: Boolean = true,
    val faint: Color = Color(0xFF6E6E76),
)

// (TEST Liquid Glass) Legacy names resolve to the chosen theme.
fun glassProvidersPalette(): ProvidersPalette {
    val t = app.netlify.zaynplay.ui.home.GlassThemes.current
    return ProvidersPalette(
        bg = t.bg2, card = t.card2, text = t.ink, muted = t.muted,
        accent = t.accent2,
        accentText = if (t.dark) t.accent1 else t.accent2,
        danger = if (t.dark) Color(0xFFFF453A) else Color(0xFFD70015), success = Color(0xFF30D158), border = t.line,
        gradient1 = t.accent1, gradient2 = t.accent2,
        onAccent = t.onAccent, dark = t.dark, faint = t.faint,
    )
}
val ProvidersLightPalette: ProvidersPalette get() = glassProvidersPalette()
val ProvidersDarkPalette: ProvidersPalette get() = glassProvidersPalette()

// ---- (Gradient look, preview zayn-play-gradient-look-preview) ----
// Twin of account-ui's brushes (modules do not depend on each
// other): Dark bg #1b1b1f->#060607, cards #2e2e34->#19191d, chips
// #26262c->#151518, selected #fff->#dedee4->#a9a9b3 black text,
// heading #fff->#d9d9de->#8f8f98; Light inverse.
// (v2.1.41 smooth) Gradient brushes are size-independent: cache by
// palette+kind instead of allocating on every recomposition.
private val gradientBrushCache = java.util.concurrent.ConcurrentHashMap<String, Brush>()
private fun ProvidersPalette.cachedBrush(kind: String, make: () -> Brush): Brush =
    gradientBrushCache.getOrPut("$kind|${app.netlify.zaynplay.ui.home.GlassThemes.currentId}|${hashCode()}") { make() }

fun ProvidersPalette.gradientBgBrush(): Brush = cachedBrush("gradientBgBrush") { Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)) }

fun ProvidersPalette.gradientCardBrush(): Brush = glassBrush()

fun ProvidersPalette.gradientChipBrush(): Brush = glassBrush()

fun ProvidersPalette.gradientSelectedBrush(): Brush = cachedBrush("gradientSelectedBrush") { Brush.linearGradient(
    0.0f to app.netlify.zaynplay.ui.home.GlassThemes.current.accent1,
    1.0f to app.netlify.zaynplay.ui.home.GlassThemes.current.accent2,
    start = Offset.Zero, end = Offset.Infinite,
) }

fun ProvidersPalette.gradientTrackBrush(): Brush = cachedBrush("gradientTrackBrush") { Brush.linearGradient(listOf(Color(0xFF787880).copy(alpha = 0.35f), Color(0xFF787880).copy(alpha = 0.35f))) }

fun ProvidersPalette.gradientHeadingStyle(
    fontSize: TextUnit, fontWeight: FontWeight,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
): TextStyle = TextStyle(
    brush = SolidColor(GlassThemes.current.ink),
    fontSize = fontSize, fontWeight = fontWeight,
    letterSpacing = letterSpacing, lineHeight = lineHeight,
)

fun ProvidersPalette.gradientMutedStyle(
    fontSize: TextUnit, fontWeight: FontWeight = FontWeight.Normal,
    lineHeight: TextUnit = TextUnit.Unspecified,
): TextStyle = TextStyle(
    brush = SolidColor(GlassThemes.current.muted),
    fontSize = fontSize, fontWeight = fontWeight, lineHeight = lineHeight,
)

/** Gradient toggle (preview .tog); same contract as the M3 Switch. */
@Composable
fun ProvidersGradientToggle(
    pal: ProvidersPalette, checked: Boolean, enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    // (Liquid Glass v6) iOS toggle: 51x31, #30D158 on,
    // rgba(120,120,128,.35) off, white knob 27, spring slide.
    val track by animateColorAsState(
        when {
            checked && enabled -> Color(0xFF30D158)
            checked -> Color(0xFF30D158).copy(alpha = 0.45f)
            else -> Color(0xFF787880).copy(alpha = 0.35f)
        },
        tween(350, easing = GlassSpring), label = "provToggleTrack",
    )
    val knobX by animateDpAsState(
        if (checked) 22.dp else 2.dp,
        tween(450, easing = GlassSpring), label = "provToggleKnob",
    )
    Box(
        modifier = Modifier.size(width = 51.dp, height = 31.dp)
            .shadow(4.dp, RoundedCornerShape(999.dp), clip = false)
            .clip(RoundedCornerShape(999.dp))
            .background(track, RoundedCornerShape(999.dp))
            .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) },
    ) {
        Box(
            modifier = Modifier.offset(x = knobX, y = 2.dp).size(27.dp)
                .shadow(5.dp, CircleShape, clip = false)
                .clip(CircleShape)
                .background(Color.White, CircleShape),
        )
    }
}

/** Primary (selected-gradient) button; disabled = track gradient. */
@Composable
fun ProvidersPrimaryButton(
    pal: ProvidersPalette, text: String, enabled: Boolean = true,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    Box(
        modifier = modifier.heightIn(min = 52.dp)
            .then(if (enabled) Modifier.inkSurface(RoundedCornerShape(999.dp)) else Modifier.glassSurface(RoundedCornerShape(999.dp), elevation = 6.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) GlassThemes.current.onInk else pal.muted,
            fontSize = 14.5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun ProvidersSecondaryButton(
    pal: ProvidersPalette, text: String, enabled: Boolean = true,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    Box(
        modifier = modifier.heightIn(min = 52.dp)
            .glassSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) pal.text else pal.muted,
            fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}


@Composable
fun providersPalette(): ProvidersPalette =
    if (isSystemInDarkTheme()) ProvidersDarkPalette else ProvidersLightPalette

/** Content width: full on phone, centred 720dp on tablet/TV (Account pattern). */
fun providersContentWidthModifier(formFactor: String): Modifier =
    if (formFactor == "phone") Modifier.fillMaxWidth()
    else Modifier.fillMaxWidth().padding(horizontal = 24.dp)

@Composable
fun ProvidersHeader(pal: ProvidersPalette, title: String) {
    // (v2.1.25 Fix 8) Back + Home buttons REMOVED (owner order) — the
    // header is the title only. Back stays via the system Back
    // button/gesture: MainActivity.handleOnBackPressed pops the
    // Providers stack (pvm.popBack()) and at the List root goes Home
    // (MainActivity.kt:654-659), so there is no dead end.
    // Height, measured from code (Home AppBar, HomeScreen.kt:446-456):
    //   Home AppBar Row = statusBarsPadding + top 10dp + 40dp content
    //     (logo/avatar boxes) + bottom 6dp = statusBar + 56dp; title
    //     21sp centred in the 40dp content -> title centre statusBar
    //     + 30dp. ProvidersHeader was statusBar + 10dp + 40dp
    //     (M3 TextButton min height) + bottom 12dp — same top and same
    //     title centre, 6dp taller overall. After the buttons go, the
    //     content would shrink to the title's ~27dp and the title
    //     would sit ~6.5dp HIGHER than Home's, so the content height
    //     is pinned to 40dp (defaultMinSize) and bottom is 6dp:
    //     now top, content height, title centre and total height all
    //     match Home's AppBar exactly. Title stays 20sp Bold.
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, color = pal.text, fontSize = 30.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun ProvidersCard(
    pal: ProvidersPalette,
    modifier: Modifier = Modifier,
    // (v2.1.29 Bug 37) Optional whole-card tap (repo card body).
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .glassSurface(RoundedCornerShape(26.dp), elevation = 12.dp)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        content()
    }
}

// ---- provider logo tile (provLogo, HTML:3066-3072; BRAND HTML:3044-3063; PALETTE HTML:3040) ----

/** Brand tiles, copied verbatim from the HTML BRAND map: name -> (bg, fg, mark). */
private val BRAND_TILES = mapOf(
    "Netflix" to Triple("#e50914", "#ffffff", "N"),
    "NetflixMirror" to Triple("#e50914", "#ffffff", "N"),
    "Netmirror" to Triple("#dc2626", "#ffffff", "NM"),
    "Disney Plus" to Triple("#0b3d91", "#ffffff", "D+"),
    "Disney" to Triple("#0b3d91", "#ffffff", "D+"),
    "Marvel" to Triple("#ec1d24", "#ffffff", "M"),
    "Star Wars" to Triple("#111827", "#ffffff", "SW"),
    "Pixar" to Triple("#0e7490", "#ffffff", "PI"),
    "Hotstar" to Triple("#1f80e0", "#ffffff", "H"),
    "Prime Video" to Triple("#00a8e1", "#ffffff", "P"),
    "YouTube" to Triple("#ff0000", "#ffffff", "▶"),
    "Twitch" to Triple("#9146ff", "#ffffff", "T"),
    "Dailymotion" to Triple("#0d0d0d", "#ffffff", "D"),
    "Jellyfin" to Triple("#7b5cff", "#ffffff", "J"),
    "HiAnime" to Triple("#e879c6", "#23121e", "HA"),
    "AniWatch" to Triple("#ffbade", "#23121e", "AW"),
    "Kisskh" to Triple("#0ea5e9", "#ffffff", "K"),
    "BanglaPlex" to Triple("#0a7a44", "#ffffff", "B"),
    "VegaMovies" to Triple("#f97316", "#ffffff", "V"),
    "MoviesDrive" to Triple("#2563eb", "#ffffff", "MD"),
    "Bollyflix" to Triple("#db2777", "#ffffff", "B"),
    "CineStream" to Triple("#0891b2", "#ffffff", "C"),
    "YTS" to Triple("#57c84b", "#10240c", "Y"),
    "MovieBox" to Triple("#e8365d", "#ffffff", "MB"),
    "HDhub4u" to Triple("#d97706", "#ffffff", "HD"),
    "StremioAddon" to Triple("#4f46e5", "#ffffff", "S"),
    "StremioX" to Triple("#4f46e5", "#ffffff", "S"),
    "XtreamIPTV" to Triple("#dc2626", "#ffffff", "X"),
    "IPTVPlayer" to Triple("#059669", "#ffffff", "TV"),
    "QuickIPTV" to Triple("#059669", "#ffffff", "TV"),
    "PublicSportsIPTV" to Triple("#16a34a", "#ffffff", "TV"),
    "AnimePahe" to Triple("#7c3aed", "#ffffff", "AP"),
    "AniList" to Triple("#02a9ff", "#ffffff", "A"),
    "Torrentio" to Triple("#334155", "#ffffff", "T"),
    "ShowBox" to Triple("#b91c1c", "#ffffff", "SB"),
    "SuperStream" to Triple("#0284c7", "#ffffff", "SS"),
    "MultiMovies" to Triple("#9333ea", "#ffffff", "MM"),
    "FlixHQ" to Triple("#0f766e", "#ffffff", "F"),
    "Sflix" to Triple("#0f766e", "#ffffff", "S"),
    "Einthusan" to Triple("#b45309", "#ffffff", "E"),
    "Tamilblasters" to Triple("#dc2626", "#ffffff", "TB"),
    "InternetArchive" to Triple("#111827", "#ffffff", "IA"),
    "Invidious" to Triple("#575757", "#ffffff", "I"),
)

private val TILE_PALETTE = listOf(
    "#e8365d", "#f97316", "#8b5cf6", "#0ea5e9", "#10b981",
    "#f43f5e", "#d97706", "#06b6d4", "#ec4899", "#65a30d",
)

/** hashStr (HTML:3041): h = (h*31 + char)|0, abs. */
private fun hashStr(s: String): Int {
    var h = 0
    for (c in s) h = (h * 31 + c.code) or 0
    return if (h == Int.MIN_VALUE) 0 else kotlin.math.abs(h)
}

private fun hexColor(hex: String): Color {
    val clean = hex.removePrefix("#")
    val v = clean.toLong(16)
    return if (clean.length == 6) Color(0xFF000000L or v) else Color(v)
}

/** provLogo: brand tile, else initials over a hashed palette colour.
 * (Liquid Glass v6) Distinct iOS gradient tiles: the brand colour
 * (or a hashed varied colour) lightened at the top-left, white
 * bold glyph — never one monochrome/accent tile for every row. */
fun providerLogo(name: String): Triple<Color, Color, String> {
    BRAND_TILES[name]?.let { return Triple(hexColor(it.first), Color.White, it.third) }
    val words = name.replace(Regex("[^A-Za-z0-9 ]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
    val mark = if (words.size > 1) {
        (words[0].first().toString() + words[1].first().toString()).uppercase()
    } else {
        name.take(2).uppercase()
    }
    return Triple(hexColor(TILE_PALETTE[hashStr(name) % TILE_PALETTE.size]), Color.White, mark)
}

private fun Color.lightened(f: Float): Color = Color(
    red = red + (1f - red) * f,
    green = green + (1f - green) * f,
    blue = blue + (1f - blue) * f,
    alpha = alpha,
)

/** (Liquid Glass v6) 32dp iOS icon tile, radius 9, two-stop
 * gradient, white bold glyph. [colors] vary per row/action. */
@Composable
fun ProviderIconTile(glyph: String, colors: Pair<Color, Color>, sizeDp: Int = 32) {
    val radius = (sizeDp * 0.28f).dp
    Box(
        modifier = Modifier.size(sizeDp.dp)
            .shadow(6.dp, RoundedCornerShape(radius), clip = false)
            .clip(RoundedCornerShape(radius))
            .background(
                Brush.linearGradient(
                    listOf(colors.first, colors.second),
                    start = Offset.Zero, end = Offset.Infinite,
                ),
                RoundedCornerShape(radius),
            )
            .border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(radius)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            glyph, color = Color.White,
            fontSize = (sizeDp * 0.44f).sp, fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center, maxLines = 1,
        )
    }
}

@Composable
fun ProviderLogoTile(name: String, sizeDp: Int = 32) {
    val (bg, _, mark) = providerLogo(name)
    ProviderIconTile(mark, bg.lightened(0.38f) to bg, sizeDp)
}

/** Repo/provider iconUrl with %size% replaced (HTML:3089: '96'), else null. */
fun iconUrl96(iconUrl: String?): String? =
    iconUrl?.takeIf { it.isNotBlank() }
        ?.replace("%size%", "96")
        ?.replace("%exact_size%", "96")
