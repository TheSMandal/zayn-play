package app.netlify.zaynplay.ui.account

import app.netlify.zaynplay.ui.home.ZaynI18n

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynGlyphIcon
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynNavbarIcon
import app.netlify.zaynplay.ui.home.ZaynNavbarSlide
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * (v2.1.22) SMOKY NOIR — the full-layout preview
 * (cloud/preview-smoky-noir-full-layout.html, 8 phones) and Settings
 * design #19 (cloud/settings-designs-20-smoky-noir.html, #19
 * 'Tiles + List'), applied in Kotlin/Compose. This file replaces
 * SettingsFrosted.kt (v2.1.20/2.1.21) ENTIRELY: no Frosted Glass
 * token may appear in this build — see the theme grep proof in
 * REPORT.md (Smoky hex present, Frosted hex zero).
 *
 * Tokens below are the preview's EXACT dark values, verbatim:
 *  mesh --bg: radial-gradient(320px 220px at 20% 5%, #7c2d12, transparent 70%),
 *    radial-gradient(300px 200px at 85% 30%, #451a03, transparent 70%),
 *    radial-gradient(280px 220px at 50% 95%, #1c0a00, transparent 70%), base #0a0a0f
 *  card glass rgba(255,255,255,.06); ink #f5f5f4; muted #b8b8c4
 *  accents #fb923c / #f59e0b; line rgba(255,255,255,.14)
 *  blur 16px; radii: phone 22px, rows card 16px, list sheet 18px, nav 999px
 *  active nav pill: linear-gradient(90deg, #ff2d20, #ff7a18), white text
 *  solid red #e8261c (tag pill, login CTA); star gold #fbbf24;
 *  downloaded green #4ade80; provider tile sky #0ea5e9
 *  avatar gradient #ff8a3d -> #e8261c (Settings #19 .av2, 84px, 38px/800)
 *  Settings #19 icons: Feather stroke icons, 22px, stroke #fb923c,
 *    2px amber underline, no chip background (`.ic-under`)
 *
 * DARK ONLY: the preview is dark-only (no light variant is specified
 * anywhere in it). No light Smoky tokens are invented here. In light
 * mode the screens keep their existing v2.1.21 standard light
 * palettes/layouts; the Smoky mesh + tokens apply in dark mode only
 * (isSystemInDarkTheme(), the app's existing mechanism).
 *
 * NOT REPRODUCIBLE (see REPORT.md — listed, never approximated):
 *  - CSS backdrop-filter: blur(16px). Compose has no backdrop blur.
 *    The glass fills use the preview's exact rgba values over the mesh
 *    drawn behind in the same tree; the blur itself is absent.
 *  - CSS box-shadows (nav 0 10px 26px rgba(0,0,0,.4), avatar glow).
 *    Compose elevation shadows are not the CSS shadow; none is drawn.
 *  - A light-mode Smoky variant (no preview spec exists for it).
 */
data class SmokyTokens(
    val meshBase: Color,
    val blobEmber: Color,
    val blobDeep: Color,
    val blobDark: Color,
    val ink: Color,
    val muted: Color,
    val desc: Color,
    val glassCard: Color,
    val glassSurface: Color,
    val line: Color,
    val lineStrong: Color,
    val line20: Color,
    val amber: Color,
    val amber2: Color,
    val redOrange1: Color,
    val redOrange2: Color,
    val solidRed: Color,
    val badgeRed2: Color,
    val star: Color,
    val green: Color,
    val providerBlue: Color,
    val avatarFrom: Color,
    val avatarTo: Color,
)

private val SMOKY_DARK_TOKENS = SmokyTokens(
    // (Gradient look) Preview dark stops as flat fallbacks; the
    // painted surfaces use AccountPalette's gradient brushes.
    meshBase = Color(0xFF1F1F1F),
    blobEmber = Color(0xFF333333),
    blobDeep = Color(0xFF1F1F1F),
    blobDark = Color(0xFF0A0A0A),
    ink = Color.White,
    muted = Color(0xFFB8B8B8),
    desc = Color(0xFFB8B8B8),
    glassCard = Color(0xFF2E2E2E),
    glassSurface = Color(0xFF383838),
    line = Color(0xFF4A4A4A),
    lineStrong = Color(0xFF4A4A4A),
    line20 = Color(0xFF4A4A4A),
    amber = Color(0xFFFFFFFF),
    amber2 = Color.White,
    redOrange1 = Color(0xFFFFFFFF),
    redOrange2 = Color.White,
    solidRed = Color.White,
    badgeRed2 = Color.White,
    star = Color(0xFFFFFFFF),
    green = Color(0xFF30D158),
    providerBlue = Color(0xFF333333),
    avatarFrom = Color(0xFFFFFFFF),
    avatarTo = Color(0xFFE2E2E2),
)

/** The preview's exact dark Smoky tokens (cached singleton — no
 * per-recomposition allocation). Call only in dark mode. */
fun smokyDarkTokens(): SmokyTokens = SMOKY_DARK_TOKENS

/** The Smoky colours as an AccountPalette (dark mode only). bg is
 * Transparent: the mesh is drawn behind the screen, never painted over. */
private val SMOKY_ACCOUNT_PALETTE = AccountDarkPalette

fun smokyAccountPalette(tokens: SmokyTokens): AccountPalette =
    if (tokens === SMOKY_DARK_TOKENS) SMOKY_ACCOUNT_PALETTE else AccountPalette(
        bg = Color(0xFF1F1F1F),
        card = tokens.glassCard,
        text = tokens.ink,
        muted = tokens.muted,
        accent = tokens.amber,
        accentText = tokens.amber,
        danger = tokens.ink,
        green = tokens.green,
        border = tokens.line,
        onAccent = Color(0xFF0A0A0A),
    )

/** Gradient mesh background: base #0a0a0f + the three preview radial
 * blobs (320x220 @20%/5% ember, 300x200 @85%/30% deep, 280x220 @50%/95%
 * dark), each fading to transparent at 70%. */
@Composable
fun SmokyMeshBackground(tokens: SmokyTokens, modifier: Modifier = Modifier) {
    // (Gradient look) Full-screen bg gradient #1b1b1f->#060607
    // (preview .scr); tokens kept in the signature for call sites.
    Box(modifier = modifier.fillMaxSize().background(AccountDarkPalette.gradientBgBrush()))
}

/**
 * (v2.1.52) The grouped list container from the v2.1.51 Settings
 * hub, now on every Settings sub-page and account page: ONE
 * radius-26 card (app black-and-white gradient surface, hairline
 * border) holding flat rows separated by AccountDivider hairlines
 * — no per-row cards, no nested cards. Callers add their own outer
 * padding via [modifier]; rows pad themselves (16dp), non-row
 * content pads 16dp horizontally to match. [sideMargin] is the
 * page inset (16dp; 0 when the parent column already pads 16dp).
 */
@Composable
fun SmokySettingsCard(
    pal: AccountPalette,
    modifier: Modifier = Modifier,
    sideMargin: Dp = 18.dp,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .padding(horizontal = sideMargin)
            .fillMaxWidth()
            .shadow(10.dp, RoundedCornerShape(28.dp))
            .clip(RoundedCornerShape(28.dp))
            .background(pal.gradientCardBrush(), RoundedCornerShape(28.dp))
            .padding(vertical = 6.dp, horizontal = 16.dp),
    ) { content() }
}

// ---- Exact Feather icons (preview SVGs, verbatim path data) ----
// The preview's icons are Feather stroke icons (24x24 viewBox,
// stroke-width 2, round caps/joins). They are rendered here from the
// SAME path data via PathParser — no redrawn substitute, no text
// glyph. Circles from the SVGs are converted to two-arc paths
// (M{cx-r} {cy}a{r} {r} 0 1 0 {2r} 0a{r} {r} 0 1 0 {-2r} 0z).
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
private const val FEATHER_SLIDERS =
    "M4 21v-7 M4 10V3 M12 21v-9 M12 8V3 M20 21v-5 M20 12V3 M1 14h6 M9 8h6 M17 16h6"
private const val FEATHER_GRID =
    "M3 3h7v7H3z M14 3h7v7h-7z M14 14h7v7h-7z M3 14h7v7H3z"
private const val FEATHER_PLAY_CIRCLE =
    "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0z M10 8l6 4-6 4z"
private const val FEATHER_FILM =
    "M4 2h16a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z " +
        "M7 2v20 M17 2v20 M2 12h20 M2 7h5 M2 17h5 M17 17h5 M17 7h5"
private const val FEATHER_EYE =
    "M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0z"
private const val FEATHER_GLOBE =
    "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0z M2 12h20 " +
        "M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z"
private const val FEATHER_INFO =
    "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0z M12 16v-4 M12 8h.01"
// (v2.1.39 owner: Settings top-right Dark/Light toggle) Feather
// "moon" and "sun", same verbatim path-data pattern as above.
private const val FEATHER_MOON =
    "M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"
// (v2.4.1 owner: System theme) Half-filled circle, same verbatim
// path-data pattern as FEATHER_MOON/FEATHER_SUN.
private const val FEATHER_AUTO =
    "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z M12 2a10 10 0 0 1 0 20z"
private const val FEATHER_SUN =
    "M12 7a5 5 0 1 0 0 10a5 5 0 1 0 0-10z " +
        "M12 1v2 M12 21v2 M4.22 4.22l1.42 1.42 M18.36 18.36l1.42 1.42 " +
        "M1 12h2 M21 12h2 M4.22 19.78l1.42-1.42 M18.36 5.64l1.42-1.42"

enum class SmokyIconKind {
    HOME, SEARCH, LIBRARY, DOWNLOADS, SETTINGS,
    SLIDERS, GRID, PLAY_CIRCLE, FILM, EYE, GLOBE, INFO, USERS, MOON, SUN, AUTO, UPDATE, BACKUP, WIFI,
}

private fun SmokyIconKind.pathData(): String = when (this) {
    SmokyIconKind.HOME -> FEATHER_HOME
    SmokyIconKind.SEARCH -> FEATHER_SEARCH
    SmokyIconKind.LIBRARY -> FEATHER_BOOKMARK
    SmokyIconKind.DOWNLOADS -> FEATHER_DOWNLOAD
    SmokyIconKind.SETTINGS -> FEATHER_SETTINGS
    SmokyIconKind.SLIDERS -> FEATHER_SLIDERS
    SmokyIconKind.GRID -> FEATHER_GRID
    SmokyIconKind.PLAY_CIRCLE -> FEATHER_PLAY_CIRCLE
    SmokyIconKind.FILM -> FEATHER_FILM
    SmokyIconKind.EYE -> FEATHER_EYE
    SmokyIconKind.GLOBE -> FEATHER_GLOBE
    SmokyIconKind.INFO -> FEATHER_INFO
    SmokyIconKind.UPDATE -> FEATHER_DOWNLOAD
    SmokyIconKind.WIFI ->
        "M5 12.55a11 11 0 0 1 14.08 0 M1.42 9a16 16 0 0 1 21.16 0 " +
            "M8.53 16.11a6 6 0 0 1 6.95 0 M12 20h.01"
    SmokyIconKind.BACKUP ->
        "M21 8v13H3V8 M1 3h22v5H1z M10 12h4"
    SmokyIconKind.MOON -> FEATHER_MOON
    SmokyIconKind.SUN -> FEATHER_SUN
    SmokyIconKind.AUTO -> FEATHER_AUTO
    // (v2.1.36 sub-profiles) Feather "users".
    SmokyIconKind.USERS ->
        "M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2 " +
            "M13 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0z " +
            "M23 21v-2a4 4 0 0 0-3-3.87 M16 3.13a4 4 0 0 1 0 7.75"
}

/** One Feather stroke icon, exact preview geometry. */
@Composable
fun SmokyIcon(kind: SmokyIconKind, color: Color, size: Dp = 21.dp, modifier: Modifier = Modifier) {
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

/**
 * (v2.1.52) Settings glyphs/tiles are the shared home-ui
 * ZaynDesign language (ZaynGlyph/ZaynIconTile — the exact hub
 * tiles), so Settings sub-pages and every other page render the
 * identical tile. These wrappers keep the SmokyIconKind call
 * sites unchanged; the mapping is the only translation.
 */
private fun SmokyIconKind.zaynGlyph(): ZaynGlyph = when (this) {
    SmokyIconKind.HOME -> ZaynGlyph.HOME
    SmokyIconKind.SEARCH -> ZaynGlyph.SEARCH
    SmokyIconKind.LIBRARY -> ZaynGlyph.LIBRARY
    SmokyIconKind.DOWNLOADS -> ZaynGlyph.DOWNLOAD
    SmokyIconKind.SETTINGS -> ZaynGlyph.SETTINGS
    SmokyIconKind.SLIDERS -> ZaynGlyph.SLIDERS
    SmokyIconKind.GRID -> ZaynGlyph.GRID
    SmokyIconKind.PLAY_CIRCLE -> ZaynGlyph.PLAY
    SmokyIconKind.FILM -> ZaynGlyph.FILM
    SmokyIconKind.EYE -> ZaynGlyph.EYE
    SmokyIconKind.GLOBE -> ZaynGlyph.GLOBE
    SmokyIconKind.INFO -> ZaynGlyph.INFO
    SmokyIconKind.USERS -> ZaynGlyph.USERS
    SmokyIconKind.MOON -> ZaynGlyph.MOON
    SmokyIconKind.SUN -> ZaynGlyph.SUN
    SmokyIconKind.AUTO -> ZaynGlyph.AUTO
    SmokyIconKind.UPDATE -> ZaynGlyph.UPDATE
    SmokyIconKind.WIFI -> ZaynGlyph.WIFI
    SmokyIconKind.BACKUP -> ZaynGlyph.BACKUP
}

@Composable
fun SettingsGlyph(
    kind: SmokyIconKind, color: Color, size: Dp = 19.dp,
    modifier: Modifier = Modifier,
) {
    ZaynGlyphIcon(kind.zaynGlyph(), color, size = size, modifier = modifier)
}

/**
 * (v2.1.51 Settings) iOS-style icon tile: 32dp, radius 10,
 * per-row gradient, top sheen, specular rim, white bold glyph —
 * rendered by the shared ZaynIconTile so the colours/material
 * match the hub exactly on every page.
 */
@Composable
fun SettingsIconTile(
    kind: SmokyIconKind, colors: Pair<Color, Color>,
    modifier: Modifier = Modifier, size: Dp = 32.dp,
) {
    ZaynIconTile(kind.zaynGlyph(), colors, modifier = modifier, size = size)
}

/** Settings #19 menu icon: 44x44 transparent box, 22px amber Feather
 * icon, 2px amber underline (`.ic-under .ic`). No chip background,
 * no border, no radius — exactly as #19 specifies. */
@Composable
fun SmokyMenuIcon(kind: SmokyIconKind, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(width = 44.dp, height = 44.dp)
            .border(
                width = 0.dp,
                color = Color.Transparent,
            ),
        contentAlignment = Alignment.Center,
    ) {
        SmokyIcon(kind, color, size = 27.dp, modifier = Modifier.align(Alignment.TopStart))
        // 2px amber underline, full box width, at the bottom edge.
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .width(44.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(
                    (if (isSystemInDarkTheme()) AccountDarkPalette else AccountLightPalette)
                        .gradientSelectedBrush(),
                    RoundedCornerShape(9.dp),
                ),
        )
    }
}

/** Centred avatar: ONE conic ring (3dp) + card-gradient inner
 * circle + gradient initial. No second ring, no border. */
@Composable
fun SmokyAvatar(initial: String, modifier: Modifier = Modifier) {
    val pal = if (isSystemInDarkTheme()) AccountDarkPalette else AccountLightPalette
    Box(
        modifier = modifier
            .size(92.dp)
            .clip(CircleShape)
            .background(pal.gradientRingBrush(), CircleShape)
            .padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.fillMaxSize()
                .clip(CircleShape)
                .background(pal.gradientCardBrush(), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                initial,
                style = pal.gradientHeadingStyle(38.sp, FontWeight.ExtraBold),
            )
        }
    }
}

/** (v2.1.25 Fix 4) Round profile photo, same 84px circle as the hub
 * avatar. Decoded off the main thread; blank/undecodable falls
 * back to the gradient initial avatar — never a blank circle.
 * (v2.1.52) Photo layout is exact: single 3dp ring, then the image
 * fills the whole inner circle (fillMaxSize, Crop, centred,
 * clipped to the circle) — no offset, no empty corners, no double
 * ring. A ring baked into the photo data itself cannot be removed
 * by layout. */
@Composable
fun SmokyProfilePhoto(photoDataUrl: String, initial: String, modifier: Modifier = Modifier) {
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, photoDataUrl) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            try {
                if (photoDataUrl.isBlank()) null
                else {
                    val base64 = if (photoDataUrl.contains(",")) photoDataUrl.substringAfter(",") else photoDataUrl
                    if (base64.isBlank()) null
                    else {
                        val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                        run { val b = bytes
                            // (ultimate opt) Sampled decode: a synced/backup
                            // photo can be full-size; avatar shows <=92dp.
                            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, bounds)
                            var sample = 1
                            while (bounds.outWidth / (sample * 2) >= 512 && bounds.outHeight / (sample * 2) >= 512) sample *= 2
                            android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                    }
                }
            } catch (e: Exception) {
                null
            }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        val pal = if (isSystemInDarkTheme()) AccountDarkPalette else AccountLightPalette
        Box(
            modifier = modifier.size(92.dp)
                .clip(CircleShape)
                .background(pal.gradientRingBrush(), CircleShape)
                .padding(3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.Center,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        }
    } else {
        SmokyAvatar(initial, modifier)
    }
}

// ---- (v2.1.37) Navbar icon style No.14 "iOS Line" (owner pick
// 2026-12-16, preview zayn-play-20-navbar-icons) ----
// Outline only, no fill; 1.65 stroke on the 24 grid, round
// caps/joins, detail strokes 1.4025, ~21dp in the dock. Selected
// state is brightness only (see dock item) — no dot, underline,
// indicator pill or fill swap. Settings knob fill = pill bg so
// the slider line breaks behind each knob, as previewed.
private fun iosLineNavPaths(kind: SmokyIconKind): Triple<String, String, String?> = when (kind) {
    SmokyIconKind.HOME -> Triple(
        "M4.5 10.8 L12 4 L19.5 10.8 V18.5 a1.5 1.5 0 0 1-1.5 1.5 H6 a1.5 1.5 0 0 1-1.5-1.5 Z",
        "M9.8 20 V14.2 a2.2 2.2 0 0 1 4.4 0 V20",
        null,
    )
    SmokyIconKind.SEARCH -> Triple(
        "M4 11a7 7 0 1 0 14 0a7 7 0 1 0-14 0z M16.2 16.2 L21 21",
        "",
        null,
    )
    SmokyIconKind.DOWNLOADS -> Triple(
        "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0z",
        "M12 7.5 V15 M8.8 12 L12 15.2 L15.2 12",
        null,
    )
    SmokyIconKind.LIBRARY -> Triple(
        "M12 6.2 C10 4.6 7 4.2 4.2 4.8 V18.6 C7 18 10 18.4 12 20 C14 18.4 17 18 19.8 18.6 V4.8 C17 4.2 14 4.6 12 6.2 Z",
        "M12 6.2 V20",
        null,
    )
    SmokyIconKind.SETTINGS -> Triple(
        "M4 7h8.8 M17.2 7H20 M4 12h2.8 M11.2 12H20 M4 17h10.8 M19.2 17H20",
        "",
        "M12.8 7a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z " +
            "M6.8 12a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z " +
            "M14.8 17a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0z",
    )
    else -> Triple("", "", null)
}

@Composable
private fun IosLineNavIcon(kind: SmokyIconKind, color: Color, knobBg: Color, size: Dp = 21.dp) {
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
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        if (detail.isNotEmpty()) {
            builder.addPath(
                pathData = PathParser().parsePathString(detail).toNodes(),
                pathFillType = PathFillType.NonZero,
                stroke = SolidColor(color),
                strokeLineWidth = 2f,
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
                strokeLineWidth = 2f,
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

/** (v2.2.2) Navbar Design 8 "Outline Glass" — owner pick
 * 2026-12-18, preview zayn-play-navbar-compact-preview, exact
 * values: height 58dp, bottom gap 12dp, side gap 12dp, radius
 * 29dp, outline icon 21dp, label 11sp, bg rgba(30,30,34,.55)
 * dark / rgba(255,255,255,.55) light, border white-38% dark /
 * black-22% light, padding 4dp, sliding pill (50dp) white->
 * #d9d9de dark / #232329->black light, selected icon scale 1.1.
 * Identical in Home, Browse and Account docks. */
@Composable
fun SmokyDock(
    active: String,
    onHome: () -> Unit,
    onSearch: () -> Unit,
    onLibrary: () -> Unit,
    onDownloads: () -> Unit,
    onSettings: () -> Unit,
    muted: Color,
    glassCard: Color,
    line: Color,
    gradient1: Color,
    gradient2: Color,
    bn: Boolean = false,
) {
    val dark = isSystemInDarkTheme()
    val routes = listOf("home", "search", "downloads", "library", "settings")
    val currentIndex = routes.indexOf(active).coerceAtLeast(0)
    val slide = remember { Animatable(ZaynNavbarSlide.lastIndex.toFloat()) }
    LaunchedEffect(currentIndex) {
        if (slide.value != currentIndex.toFloat()) {
            slide.animateTo(currentIndex.toFloat(), tween(450, easing = CubicBezierEasing(0.3f, 1.15f, 0.35f, 1f)))
        }
        ZaynNavbarSlide.lastIndex = currentIndex
    }
    val dockBg = if (dark) Color(0xFF2E2E2E) else Color(0xFFF7F7F7)
    val dockBorder = if (dark) Color(0xFF4A4A4A) else Color(0xFFCFCFCF)
    val pillBrush = if (dark) Brush.verticalGradient(listOf(Color.White, Color(0xFFE2E2E2)))
        else Brush.verticalGradient(listOf(Color(0xFF333333), Color(0xFF1A1A1A)))
    Box(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().height(58.dp)
                .shadow(12.dp, RoundedCornerShape(29.dp))
                .clip(RoundedCornerShape(29.dp))
                .background(dockBg, RoundedCornerShape(29.dp))
                .border(1.dp, dockBorder, RoundedCornerShape(29.dp))
                .padding(4.dp),
        ) {
            val slot = (maxWidth) / 5
            Box(
                modifier = Modifier.width(slot).height(50.dp)
                    .graphicsLayer { translationX = slot.toPx() * slide.value } // (v2.6.5 perf) layer phase, not layout
                    .shadow(4.dp, RoundedCornerShape(999.dp))
                    .clip(RoundedCornerShape(999.dp))
                    .background(pillBrush, RoundedCornerShape(999.dp)),
            )
            Row(modifier = Modifier.fillMaxWidth().height(50.dp), verticalAlignment = Alignment.CenterVertically) {
                run {
                    val fg by animateColorAsState(
                        if (active == "home") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFEDEDED) else Color(0xFF333333),
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (active == "home") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onHome() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
                            ZaynNavbarIcon("home") { fg }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(ZaynI18n.t("Home", "হোম"), color = fg, fontSize = 11.sp, lineHeight = 12.sp,
                            fontWeight = if (active == "home") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (active == "search") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFEDEDED) else Color(0xFF333333),
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (active == "search") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onSearch() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
                            ZaynNavbarIcon("search") { fg }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(ZaynI18n.t("Search", "খুঁজুন"), color = fg, fontSize = 11.sp, lineHeight = 12.sp,
                            fontWeight = if (active == "search") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (active == "downloads") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFEDEDED) else Color(0xFF333333),
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (active == "downloads") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onDownloads() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
                            ZaynNavbarIcon("downloads") { fg }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(ZaynI18n.t("Downloads", "ডাউনলোড"), color = fg, fontSize = 11.sp, lineHeight = 12.sp,
                            fontWeight = if (active == "downloads") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (active == "library") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFEDEDED) else Color(0xFF333333),
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (active == "library") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onLibrary() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
                            ZaynNavbarIcon("library") { fg }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(ZaynI18n.t("Library", "লাইব্রেরি"), color = fg, fontSize = 11.sp, lineHeight = 12.sp,
                            fontWeight = if (active == "library") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
                run {
                    val fg by animateColorAsState(
                        if (active == "settings") (if (dark) Color(0xFF0A0A0A) else Color.White)
                        else if (dark) Color(0xFFEDEDED) else Color(0xFF333333),
                        tween(300), label = "navFg",
                    )
                    val scale by animateFloatAsState(if (active == "settings") 1.1f else 1f, tween(400, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)), label = "navScale")
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(999.dp))
                            .clickable { onSettings() },
                    ) {
                        Box(modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
                            ZaynNavbarIcon("settings") { fg }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(ZaynI18n.t("Settings", "সেটিংস"), color = fg, fontSize = 11.sp, lineHeight = 12.sp,
                            fontWeight = if (active == "settings") FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/** Dark-mode gate for the Smoky theme (existing mechanism). */
@Composable
fun isSmokyDark(): Boolean = isSystemInDarkTheme()
