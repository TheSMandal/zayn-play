package app.netlify.zaynplay.ui.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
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
)

val ProvidersLightPalette = ProvidersPalette(
    bg = Color(0xFFF2F3F7),
    card = Color.White,
    text = Color(0xFF111111),
    muted = Color(0xFF666666),
    accent = Color(0xFFE8261C),
    accentText = Color(0xFFE8261C),
    danger = Color(0xFFD32F2F),
    success = Color(0xFFE8261C),
    border = Color(0xFFE0E0E0),
    gradient1 = Color(0xFFE8261C),
    gradient2 = Color(0xFFFF7A1A),
)

val ProvidersDarkPalette = ProvidersPalette(
    // (v2.1.25 full-app audit) Transparent: the ember mesh is drawn
    // behind by ProvidersUiHost, never painted over — same pattern as
    // smokyBrowsePalette / smokyAccountPalette.
    bg = Color.Transparent,
    card = Color.White.copy(alpha = 0.06f),
    text = Color(0xFFF5F5F4),
    muted = Color(0xFFB8B8C4),
    accent = Color(0xFFFB923C),
    accentText = Color(0xFFFB923C),
    danger = Color(0xFFEF5350),
    success = Color(0xFFFB923C),
    border = Color.White.copy(alpha = 0.14f),
    gradient1 = Color(0xFFFF2D20),
    gradient2 = Color(0xFFFF7A18),
)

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
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp).defaultMinSize(minHeight = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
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
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(pal.card, RoundedCornerShape(18.dp))
            .border(1.dp, pal.border, RoundedCornerShape(18.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(14.dp),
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

/** provLogo (HTML:3066-3072): brand tile, else initials over a hashed palette colour. */
fun providerLogo(name: String): Triple<Color, Color, String> {
    BRAND_TILES[name]?.let { return Triple(hexColor(it.first), hexColor(it.second), it.third) }
    val words = name.replace(Regex("[^A-Za-z0-9 ]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
    val mark = if (words.size > 1) {
        (words[0].first().toString() + words[1].first().toString()).uppercase()
    } else {
        name.take(2).uppercase()
    }
    val bg = TILE_PALETTE[hashStr(name.ifBlank { "?" }) % TILE_PALETTE.size]
    return Triple(hexColor(bg), Color.White, mark)
}

@Composable
fun ProviderLogoTile(name: String, sizeDp: Int = 44) {
    val (bg, fg, mark) = providerLogo(name)
    Box(
        modifier = Modifier.size(sizeDp.dp).background(bg, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(mark, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** Repo/provider iconUrl with %size% replaced (HTML:3089: '96'), else null. */
fun iconUrl96(iconUrl: String?): String? =
    iconUrl?.takeIf { it.isNotBlank() }
        ?.replace("%size%", "96")
        ?.replace("%exact_size%", "96")
