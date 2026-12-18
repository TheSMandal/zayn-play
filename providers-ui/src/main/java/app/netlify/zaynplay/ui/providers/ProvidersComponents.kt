package app.netlify.zaynplay.ui.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynLetterTile
import app.netlify.zaynplay.ui.home.ZaynTiles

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
 * (v2.1.52) Settings-hub parity: grouped radius-26 lists and the
 * shared colourful iOS gradient icon tiles (home-ui ZaynDesign,
 * exact nine ZaynTiles pairs) on every Providers page. Page/card
 * backgrounds stay the black-and-white Dark/Light gradients above;
 * only icon tiles, badges, chips and primary actions carry colour.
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
    val onAccent: Color = Color(0xFF0A0A0A),
    // (Gradient look) Which preview token set the brushes use.
    val dark: Boolean = true,
    val faint: Color = Color(0xFF9A9A9A),
)

// (v2.6.8 grey theme) Flat mid tones of Dark #333333 -> #0A0A0A /
// Light #FFFFFF -> #E2E2E2; screen backgrounds use gradientBgBrush.
val ProvidersLightPalette = ProvidersPalette(
    bg = Color(0xFFF2F2F2),
    card = Color(0xFFFFFFFF),
    text = Color(0xFF1A1A1A),
    muted = Color(0xFF555555),
    accent = Color(0xFF262626),
    accentText = Color(0xFF262626),
    danger = Color(0xFF262626),
    success = Color(0xFF30D158),
    border = Color(0xFFCFCFCF),
    gradient1 = Color(0xFF262626),
    gradient2 = Color(0xFF262626),
    onAccent = Color(0xFFFFFFFF),
    dark = false,
    faint = Color(0xFF767676),
)

val ProvidersDarkPalette = ProvidersPalette(
    bg = Color(0xFF1F1F1F),
    card = Color(0xFF2E2E2E),
    text = Color.White,
    muted = Color(0xFFB8B8B8),
    accent = Color.White,
    accentText = Color(0xFFFFFFFF),
    danger = Color.White,
    success = Color(0xFF30D158),
    border = Color(0xFF4A4A4A),
    gradient1 = Color(0xFFFFFFFF),
    gradient2 = Color.White,
    onAccent = Color(0xFF0A0A0A),
    dark = true,
    faint = Color(0xFF9A9A9A),
)

// ---- (Gradient look, preview zayn-play-gradient-look-preview) ----
// Twin of account-ui's brushes (modules do not depend on each
// other): Dark bg #1b1b1f->#060607, cards #2e2e34->#19191d, chips
// #26262c->#151518, selected #fff->#dedee4->#a9a9b3 black text,
// heading #fff->#d9d9de->#8f8f98; Light inverse.
// (v2.1.41 smooth) Gradient brushes are size-independent: cache by
// palette+kind instead of allocating on every recomposition.
private val gradientBrushCache = java.util.concurrent.ConcurrentHashMap<String, Brush>()
private fun ProvidersPalette.cachedBrush(kind: String, make: () -> Brush): Brush =
    gradientBrushCache.getOrPut("$kind|${hashCode()}") { make() }

// (v2.6.8 owner-approved grey theme, preview
// zayn-play-home-grey-preview) Dark bg gradient #333333 -> #0A0A0A,
// Light bg gradient #FFFFFF -> #E2E2E2; cards/chips/nav/sheets in
// matching neutral-grey tones, subtle grey borders, white text on
// Dark / near-black text on Light. Brand accents (PLAY teal-blue
// gradient, green dot, provider icons, hero tag) unchanged.
fun ProvidersPalette.gradientBgBrush(): Brush = cachedBrush("gradientBgBrush") { Brush.verticalGradient(
    0.0f to if (dark) Color(0xFF333333) else Color(0xFFFFFFFF),
    1.0f to if (dark) Color(0xFF0A0A0A) else Color(0xFFE2E2E2),
) }

fun ProvidersPalette.gradientCardBrush(): Brush = cachedBrush("gradientCardBrush") { Brush.linearGradient(
    0.0f to if (dark) Color(0xFF3A3A3A) else Color(0xFFFFFFFF),
    1.0f to if (dark) Color(0xFF262626) else Color(0xFFEDEDED),
    start = Offset.Zero, end = Offset.Infinite,
) }

fun ProvidersPalette.gradientChipBrush(): Brush = cachedBrush("gradientChipBrush") { Brush.linearGradient(
    listOf(
        if (dark) Color(0xFF454545) else Color(0xFFF2F2F2),
        if (dark) Color(0xFF333333) else Color(0xFFE2E2E2),
    ),
    start = Offset.Zero, end = Offset.Infinite,
) }

fun ProvidersPalette.gradientSelectedBrush(): Brush = cachedBrush("gradientSelectedBrush") { Brush.linearGradient(
    0.0f to if (dark) Color.White else Color(0xFF333333),
    1.0f to if (dark) Color(0xFFE2E2E2) else Color(0xFF1A1A1A),
    start = Offset.Zero, end = Offset.Infinite,
) }

fun ProvidersPalette.gradientTrackBrush(): Brush = cachedBrush("gradientTrackBrush") { Brush.linearGradient(
    listOf(
        if (dark) Color(0xFFA6A6A6).copy(alpha = 0.40f) else Color(0xFF787878).copy(alpha = 0.32f),
        if (dark) Color(0xFFA6A6A6).copy(alpha = 0.40f) else Color(0xFF787878).copy(alpha = 0.32f),
    ),
    start = Offset.Zero, end = Offset.Infinite,
) }

fun ProvidersPalette.gradientHeadingStyle(
    fontSize: TextUnit, fontWeight: FontWeight,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
): TextStyle = TextStyle(
    brush = Brush.verticalGradient(
        0.0f to if (dark) Color.White else Color(0xFF1A1A1A),
        1.0f to if (dark) Color.White else Color(0xFF1A1A1A),
    ),
    fontSize = fontSize, fontWeight = fontWeight,
    letterSpacing = letterSpacing, lineHeight = lineHeight,
)

fun ProvidersPalette.gradientMutedStyle(
    fontSize: TextUnit, fontWeight: FontWeight = FontWeight.Normal,
    lineHeight: TextUnit = TextUnit.Unspecified,
): TextStyle = TextStyle(
    brush = Brush.verticalGradient(
        listOf(
            if (dark) Color(0xFFD9D9D9) else Color(0xFF4A4A4A),
            if (dark) Color(0xFF9A9A9A) else Color(0xFF8A8A8A),
        ),
    ),
    fontSize = fontSize, fontWeight = fontWeight, lineHeight = lineHeight,
)

/** Settings-hub tile gradient (exact ZaynTiles pair, diagonal). */
fun providersTileBrush(colors: Pair<Color, Color>): Brush = Brush.linearGradient(
    listOf(colors.first, colors.second),
    start = Offset.Zero, end = Offset.Infinite,
)

/** Gradient toggle (preview .tog); same contract as the M3 Switch. */
@Composable
fun ProvidersGradientToggle(
    pal: ProvidersPalette, checked: Boolean, enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Box(
        modifier = Modifier.size(width = 56.dp, height = 34.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (checked && enabled) Brush.linearGradient(listOf(Color(0xFF30D158), Color(0xFF30D158))) else pal.gradientTrackBrush(),
                RoundedCornerShape(999.dp),
            )
            .border(1.dp, pal.border, RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier.size(28.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(
                    Brush.linearGradient(
                        when {
                            checked -> listOf(Color(0xFFFFFFFF), Color(0xFFD9D9D9), Color(0xFFB8B8B8))
                            pal.dark -> listOf(Color(0xFF9A9A9A), Color(0xFF555555), Color(0xFF3D3D3D))
                            else -> listOf(Color(0xFFFFFFFF), Color(0xFFD9D9D9), Color(0xFFB8B8B8))
                        },
                        start = Offset.Zero, end = Offset.Infinite,
                    ),
                    androidx.compose.foundation.shape.CircleShape,
                ),
        )
    }
}

/** Primary (selected-gradient) button; disabled = track gradient. */
@Composable
fun ProvidersPrimaryButton(
    pal: ProvidersPalette, text: String, enabled: Boolean = true,
    modifier: Modifier = Modifier,
    // (v2.1.52) Primary actions wear their Settings tile colour
    // (providers teal by default; update green, playback pink…).
    tileColors: Pair<Color, Color> = ZaynTiles.providers,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (enabled) providersTileBrush(tileColors) else pal.gradientTrackBrush(),
                RoundedCornerShape(999.dp),
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) Color.White else pal.muted,
            fontSize = 15.5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

/** Secondary (card-gradient) button. */
@Composable
fun ProvidersSecondaryButton(
    pal: ProvidersPalette, text: String, enabled: Boolean = true,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(pal.gradientCardBrush(), RoundedCornerShape(999.dp))
            .border(1.dp, pal.border, RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) pal.text else pal.muted,
            fontSize = 15.5.sp, fontWeight = FontWeight.Bold,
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
fun ProvidersHeader(
    pal: ProvidersPalette, title: String,
    glyph: ZaynGlyph? = null,
    tileColors: Pair<Color, Color> = ZaynTiles.providers,
) {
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
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp).defaultMinSize(minHeight = 42.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) {
            ZaynIconTile(glyph, tileColors)
            Spacer(Modifier.width(12.dp))
        }
        Text(
            title,
            style = pal.gradientHeadingStyle(20.sp, FontWeight.Bold),
            textAlign = if (glyph != null) TextAlign.Start else TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        if (glyph != null) Spacer(Modifier.width(44.dp))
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
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(pal.gradientCardBrush(), RoundedCornerShape(26.dp))
            .border(1.dp, pal.border, RoundedCornerShape(26.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        content()
    }
}

/**
 * (v2.1.52) The Settings-hub grouped list: ONE radius-26 card,
 * flat rows inside, hairline dividers inset past the icon tile.
 * Background stays the B&W card gradient in Dark and Light alike.
 */
@Composable
fun ProvidersGroupedList(
    pal: ProvidersPalette,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(pal.gradientCardBrush(), RoundedCornerShape(26.dp))
            .border(1.dp, pal.border, RoundedCornerShape(26.dp))
            .padding(vertical = 4.dp),
        content = content,
    )
}

/** Hairline divider inset past the row's icon tile (Settings hub). */
@Composable
fun ProvidersDivider(pal: ProvidersPalette, inset: androidx.compose.ui.unit.Dp = 60.dp) {
    Box(
        modifier = Modifier.fillMaxWidth()
            .padding(start = inset, end = 16.dp)
            .height(1.dp)
            .background(pal.border),
    )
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

/** provLogo (HTML:3066-3072): brand tile, else initials over a hashed palette colour. */
fun providerLogo(name: String): Triple<Color, Color, String> {
    // (v2.1.30 B&W) Provider tiles are monochrome: dark grey tile,
    // white initials, in both modes (brand mark text kept).
    BRAND_TILES[name]?.let { return Triple(Color(0xFF333333), Color.White, it.third) }
    val words = name.replace(Regex("[^A-Za-z0-9 ]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
    val mark = if (words.size > 1) {
        (words[0].first().toString() + words[1].first().toString()).uppercase()
    } else {
        name.take(2).uppercase()
    }
    return Triple(Color(0xFF333333), Color.White, mark)
}

@Composable
fun ProviderLogoTile(name: String, sizeDp: Int = 44) {
    // (v2.1.52) Colourful Settings-material letter tile: the same
    // provider name always gets the same exact ZaynTiles pair on
    // every page (ZaynTiles.forName); brand mark text is kept.
    val (_, _, mark) = providerLogo(name)
    ZaynLetterTile(mark, ZaynTiles.forName(name), size = sizeDp.dp) {
        Text(
            mark, color = Color.White,
            fontSize = if (sizeDp >= 54) 17.sp else if (sizeDp >= 44) 15.sp else 12.sp,
            fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/** Repo/provider iconUrl with %size% replaced (HTML:3089: '96'), else null. */
fun iconUrl96(iconUrl: String?): String? =
    iconUrl?.takeIf { it.isNotBlank() }
        ?.replace("%size%", "96")
        ?.replace("%exact_size%", "96")
