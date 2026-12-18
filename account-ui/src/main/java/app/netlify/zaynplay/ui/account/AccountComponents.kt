package app.netlify.zaynplay.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (Phase 3) Shared Account UI tokens + rows, mirroring the Browse
 * palette pattern (hardcoded Home tokens).
 * (v2.1.22 Smoky Noir, v2.1.25 full-app audit) The DARK palette is
 * the Smoky tokens, verbatim (= smokyAccountPalette): base #0a0a0f
 * via Transparent bg (the mesh is drawn behind), glass card
 * rgba(255,255,255,.06), ink #f5f5f4, muted #b8b8c4, accent amber
 * #fb923c, line rgba(255,255,255,.14). The old dark values (pure
 * black bg/card, GREEN #22B05A accent) are gone: every dark screen
 * already derived the Smoky palette before this change, so rendered
 * output is unchanged — this aligns the definition itself so the
 * green/black values cannot leak back through any consumer
 * (AccountUiHost's host background, the `dest == null` box).
 * Light keeps its existing standard palette — it renders in
 * Light mode and in System mode on a White-mode phone (v2.4.1);
 * the values are not re-invented here.
 */
data class AccountPalette(
    val bg: Color,
    val card: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val accentText: Color,
    val danger: Color,
    val green: Color,
    val border: Color,
    // (v2.1.30 B&W) Text/icon colour ON the accent (white pill in
    // dark -> black; black pill in light -> white).
    val onAccent: Color = Color(0xFF0A0A0A),
    // (Settings redesign preview) card2 = icon-tile/chip surface,
    // faint = section titles/chevrons.
    val card2: Color = Color(0xFF383838),
    val faint: Color = Color(0xFF9A9A9A),
    // (Gradient look) Which preview token set the brushes below use.
    val dark: Boolean = true,
)

// (v2.6.8 grey theme) Flat mid tones of Dark #333333 -> #0A0A0A /
// Light #FFFFFF -> #E2E2E2; screen backgrounds use gradientBgBrush.
val AccountLightPalette = AccountPalette(
    bg = Color(0xFFF2F2F2),
    card = Color(0xFFFFFFFF),
    text = Color(0xFF1A1A1A),
    muted = Color(0xFF555555),
    accent = Color(0xFF262626),
    accentText = Color(0xFF262626),
    danger = Color(0xFF262626),
    green = Color(0xFF30D158),
    border = Color(0xFFCFCFCF),
    onAccent = Color(0xFFFFFFFF),
    card2 = Color(0xFFEDEDED),
    faint = Color(0xFF767676),
    dark = false,
)

val AccountDarkPalette = AccountPalette(
    bg = Color(0xFF1F1F1F),
    card = Color(0xFF2E2E2E),
    text = Color.White,
    muted = Color(0xFFB8B8B8),
    accent = Color.White,
    accentText = Color(0xFFFFFFFF),
    danger = Color.White,
    green = Color(0xFF30D158),
    border = Color(0xFF4A4A4A),
    onAccent = Color(0xFF0A0A0A),
    card2 = Color(0xFF383838),
    faint = Color(0xFF9A9A9A),
    dark = true,
)

// ---- (Gradient look, preview zayn-play-gradient-look-preview) ----
// Dark: bg #1b1b1f->#060607, cards #2e2e34->#19191d, chips
// #26262c->#151518, selected/primary #fff->#dedee4->#a9a9b3 with
// black text, heading text #fff->#d9d9de->#8f8f98. Light is the
// preview inverse. Flat palette fields above are the mid stops, for
// the few M3 slots that only accept a Color (slider, text fields).
// (v2.1.41 smooth) Gradient brushes are size-independent: cache by
// palette+kind instead of allocating on every recomposition.
private val gradientBrushCache = java.util.concurrent.ConcurrentHashMap<String, Brush>()
private fun AccountPalette.cachedBrush(kind: String, make: () -> Brush): Brush =
    gradientBrushCache.getOrPut("$kind|${hashCode()}") { make() }

// (v2.6.8 owner-approved grey theme, preview
// zayn-play-home-grey-preview) Dark bg gradient #333333 -> #0A0A0A,
// Light bg gradient #FFFFFF -> #E2E2E2; cards/chips/nav/sheets in
// matching neutral-grey tones, subtle grey borders, white text on
// Dark / near-black text on Light. Brand accents (PLAY teal-blue
// gradient, green dot, provider icons, hero tag) unchanged.
fun AccountPalette.gradientBgBrush(): Brush = cachedBrush("gradientBgBrush") { Brush.verticalGradient(
    0.0f to if (dark) Color(0xFF333333) else Color(0xFFFFFFFF),
    1.0f to if (dark) Color(0xFF0A0A0A) else Color(0xFFE2E2E2),
) }

fun AccountPalette.gradientCardBrush(): Brush = cachedBrush("gradientCardBrush") { Brush.linearGradient(
    0.0f to if (dark) Color(0xFF3A3A3A) else Color(0xFFFFFFFF),
    1.0f to if (dark) Color(0xFF262626) else Color(0xFFEDEDED),
    start = Offset.Zero, end = Offset.Infinite,
) }

fun AccountPalette.gradientChipBrush(): Brush = cachedBrush("gradientChipBrush") { Brush.linearGradient(
    listOf(
        if (dark) Color(0xFF454545) else Color(0xFFF2F2F2),
        if (dark) Color(0xFF333333) else Color(0xFFE2E2E2),
    ),
    start = Offset.Zero, end = Offset.Infinite,
) }

fun AccountPalette.gradientSelectedBrush(): Brush = cachedBrush("gradientSelectedBrush") { Brush.linearGradient(
    0.0f to if (dark) Color.White else Color(0xFF333333),
    1.0f to if (dark) Color(0xFFE2E2E2) else Color(0xFF1A1A1A),
    start = Offset.Zero, end = Offset.Infinite,
) }

fun AccountPalette.gradientTrackBrush(): Brush = cachedBrush("gradientTrackBrush") { Brush.linearGradient(
    listOf(
        if (dark) Color(0xFFA6A6A6).copy(alpha = 0.40f) else Color(0xFF787878).copy(alpha = 0.32f),
        if (dark) Color(0xFFA6A6A6).copy(alpha = 0.40f) else Color(0xFF787878).copy(alpha = 0.32f),
    ),
    start = Offset.Zero, end = Offset.Infinite,
) }

/** Conic profile-picture ring (preview .ava). */
fun AccountPalette.gradientRingBrush(): Brush = cachedBrush("gradientRingBrush") { Brush.sweepGradient(
    if (dark) {
        listOf(Color(0xFFE2E2E2), Color(0xFFE2E2E2), Color(0xFFE2E2E2), Color(0xFFE2E2E2), Color(0xFFE2E2E2))
    } else {
        listOf(Color(0xFF555555), Color(0xFF555555), Color(0xFF555555), Color(0xFF555555), Color(0xFF555555))
    },
) }

fun AccountPalette.gradientHeadingBrush(): Brush = cachedBrush("gradientHeadingBrush") { Brush.verticalGradient(
    0.0f to if (dark) Color.White else Color(0xFF1A1A1A),
    1.0f to if (dark) Color.White else Color(0xFF1A1A1A),
) }

fun AccountPalette.gradientMutedBrush(): Brush = cachedBrush("gradientMutedBrush") { Brush.verticalGradient(
    listOf(
        if (dark) Color(0xFFB8B8B8) else Color(0xFF555555),
        if (dark) Color(0xFFB8B8B8) else Color(0xFF555555),
    ),
) }

fun AccountPalette.gradientHeadingStyle(
    fontSize: TextUnit, fontWeight: FontWeight,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
): TextStyle = TextStyle(
    brush = gradientHeadingBrush(), fontSize = fontSize,
    fontWeight = fontWeight, letterSpacing = letterSpacing, lineHeight = lineHeight,
)

fun AccountPalette.gradientMutedStyle(
    fontSize: TextUnit, fontWeight: FontWeight = FontWeight.Normal,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
): TextStyle = TextStyle(
    brush = gradientMutedBrush(), fontSize = fontSize,
    fontWeight = fontWeight, letterSpacing = letterSpacing, lineHeight = lineHeight,
)

/** Gradient toggle (preview .tog): selected-gradient track + dark
 * thumb when ON, track-gradient + grey thumb when OFF. Same
 * checked/onCheckedChange contract as the M3 Switch it replaces. */
@Composable
fun AccountGradientToggle(
    pal: AccountPalette, checked: Boolean, enabled: Boolean = true,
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
                            checked && pal.dark -> listOf(Color(0xFF4A4A4A), Color(0xFF262626), Color(0xFF1A1A1A))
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

/** Gradient dialog surface (preview .dlg): card-gradient box in a
 * plain Dialog, same slots/dismiss contract as the AlertDialogs. */
@Composable
fun AccountGradientDialog(
    pal: AccountPalette,
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismissRequest) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(pal.gradientCardBrush(), RoundedCornerShape(26.dp))
                .border(1.dp, pal.border, RoundedCornerShape(26.dp))
                .padding(24.dp),
        ) {
            title()
            Spacer(Modifier.height(12.dp))
            text()
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dismissButton != null) dismissButton()
                confirmButton()
            }
        }
    }
}

/** Preview TV icon (owner pick 2026-12-18, exact preview
 * artwork everywhere): separate antenna strokes #00C9B7,
 * teal -> blue gradient TV (#00D6C0 -> #0A8FD6) with a sharp
 * white play triangle, on a
 * TRANSPARENT background inside the app so it matches the Dark
 * and Light theme colours (owner order). Same artwork in Dark
 * and Light, on login/signup/OTP, profiles and update. The
 * exact white-tile version is the launcher icon / email /
 * website / README logo.
 * (v2.7.0) Unique resource name ic_preview_tv_logo in
 * drawable-nodpi: the old name ic_logo_mark collided with a
 * library vector of the same name whose default/night configs
 * outranked our xxxhdpi PNG in Dark mode, so Settings ->
 * Update (and every AccountGradientLogo surface in Dark)
 * showed the library's white spotlight artwork instead of
 * the preview TV icon. A unique nodpi name cannot collide. */
@Composable
fun AccountGradientLogo(
    pal: AccountPalette,
    size: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    androidx.compose.foundation.Image(
        painter = androidx.compose.ui.res.painterResource(
            app.netlify.zaynplay.accountui.R.drawable.ic_preview_tv_logo,
        ),
        contentDescription = "Zayn Play logo",
        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        modifier = modifier.size(size),
    )
}


@Composable
fun accountPalette(): AccountPalette =
    if (isSystemInDarkTheme()) AccountDarkPalette else AccountLightPalette

/** Content width: full on phone, centred 720dp on tablet/TV. */
fun contentWidthModifier(formFactor: String): Modifier =
    if (formFactor == "phone") Modifier.fillMaxWidth()
    else Modifier.fillMaxWidth().padding(horizontal = 24.dp)

/** Settings sub-page header: title only — no Back / Home buttons.
 * (v2.1.25 Fix 8) The "‹ Back" + "Home" TextButtons are removed:
 * back navigation is the system Back button/gesture only
 * (MainActivity → AccountViewModel.popBack()). The title keeps its
 * 20sp Bold. `statusBarsPadding()` + top 10dp puts the title's top
 * at statusBar + 10dp, exactly Home's AppBar top (HomeScreen
 * AppBar: same statusBarsPadding + top 10dp); before Fix 8 the two
 * 40dp TextButtons forced the Row to 40dp and centred the title
 * ~8dp lower. Bottom stays 12dp, horizontal stays 16dp. */
@Composable
fun AccountHeader(
    pal: AccountPalette, title: String,
    onBack: (() -> Unit)? = null, subtitle: String? = null,
) {
    // (Settings redesign preview) Circular back button, centred
    // title + muted subtitle, balanced side slots.
    // (owner: bigger back/arrow everywhere) 42dp circle + 19sp
    // arrow -> 52dp circle + 26sp bold arrow; side slots match
    // so the title stays centred.
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Box(
                modifier = Modifier.size(52.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(pal.gradientChipBrush(), androidx.compose.foundation.shape.CircleShape)
                    .border(1.dp, pal.border, androidx.compose.foundation.shape.CircleShape)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) { Text("\u2190", color = pal.text, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold) }
        } else {
            Spacer(Modifier.width(52.dp))
        }
        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                title, style = pal.gradientHeadingStyle(20.sp, FontWeight.Bold),
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle, style = pal.gradientMutedStyle(12.5.sp),
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.width(52.dp))
    }
}

/** (v2.1.29 S1) 1dp divider between rows inside a settings card,
 * inset to the row title start (card padding 16 + row padding 8). */
@Composable
fun AccountDivider(pal: AccountPalette, inset: Dp? = null) {
    // (v2.1.52) Grouped Settings list everywhere: hairline inset
    // past the icon tile (16 row padding + 32 tile + 12 gap = 60),
    // exactly as the v2.1.51 hub. Callers may pass a wider inset
    // for poster/avatar rows.
    Box(
        modifier = Modifier.fillMaxWidth().padding(start = inset ?: 0.dp)
            .height(1.dp).background(pal.border),
    )
}

/**
 * (v2.1.52) Category tile for a settings/account row, from the
 * shared ZaynTiles pairs (exact hub colours). Explicit glyph/tile
 * arguments win; otherwise the row title (English or Bengali)
 * picks its category, so every existing row gets the hub's
 * colourful tile without logic or navigation changes.
 */
fun accountRowTile(title: String): Pair<ZaynGlyph, Pair<Color, Color>> {
    val t = title.lowercase()
    fun has(vararg keys: String) = keys.any { t.contains(it) }
    return when {
        has("subtitle", "সাবটাইটেল") -> ZaynGlyph.EYE to ZaynTiles.playback
        has("gesture", "swipe", "double-tap", "hold for", "seek amount", "জেসচার", "সোয়াইপ", "ডাবল", "ধরে রাখলে", "সিকের") ->
            ZaynGlyph.SLIDERS to ZaynTiles.playback
        has("playback", "player", "resume", "reuse link", "show info", "audio", "video quality",
            "server", "source priority", "title max", "প্লেব্যাক", "প্লেয়ার", "রিজিউম", "লিংক আবার",
            "তথ্য দেখান", "অডিও", "ভিডিওর মান", "সার্ভার", "সোর্সের", "শিরোনামের") ->
            ZaynGlyph.PLAY to ZaynTiles.playback
        has("backup", "restore", "app log", "ব্যাকআপ", "রিস্টোর", "অ্যাপ লগ") ->
            if (has("app log", "অ্যাপ লগ")) ZaynGlyph.LIST to ZaynTiles.backup
            else ZaynGlyph.BACKUP to ZaynTiles.backup
        has("update", "plugin", "আপডেট", "প্লাগইন") -> ZaynGlyph.UPDATE to ZaynTiles.update
        has("language", "ভাষা") -> ZaynGlyph.GLOBE to ZaynTiles.language
        has("email", "ইমেল") -> ZaynGlyph.MAIL to ZaynTiles.language
        has("mobile", "phone", "মোবাইল") -> ZaynGlyph.PHONE to ZaynTiles.providers
        has("date of birth", "জন্ম") -> ZaynGlyph.CALENDAR to ZaynTiles.media
        has("preferred media", "media", "মিডিয়া") -> ZaynGlyph.FILM to ZaynTiles.media
        has("provider", "প্রোভাইডার") -> ZaynGlyph.GRID to ZaynTiles.providers
        has("profile", "account", "name", "photo", "sex", "gender", "ask profile",
            "প্রোফাইল", "অ্যাকাউন্ট", "নাম", "ছবি", "লিঙ্গ") ->
            ZaynGlyph.USERS to ZaynTiles.profiles
        has("version", "about", "disclaimer", "ভার্সন", "সম্পর্কে", "দায়") ->
            ZaynGlyph.INFO to ZaynTiles.about
        has("download", "storage", "ডাউনলোড", "স্টোরেজ") ->
            ZaynGlyph.DOWNLOAD to ZaynTiles.update
        has("cache", "buffer", "ক্যাশ", "বাফার") -> ZaynGlyph.SERVER to ZaynTiles.general
        has("dns") -> ZaynGlyph.GLOBE to ZaynTiles.general
        has("wi-fi", "wifi") -> ZaynGlyph.GLOBE to ZaynTiles.general
        has("battery", "ব্যাটারি") -> ZaynGlyph.BELL to ZaynTiles.general
        has("history", "continue watching", "ইতিহাস") -> ZaynGlyph.CLOCK to ZaynTiles.general
        has("reset", "clear", "রিসেট", "মুছুন") -> ZaynGlyph.TRASH to ZaynTiles.general
        has("layout", "লেআউট") -> ZaynGlyph.GRID to ZaynTiles.general
        has("poster", "পোস্টার") -> ZaynGlyph.FILM to ZaynTiles.general
        has("trending", "ট্রেন্ডিং") -> ZaynGlyph.STAR to ZaynTiles.general
        else -> ZaynGlyph.SLIDERS to ZaynTiles.general
    }
}

/** (v2.1.29 item 4) Live installed version from PackageManager —
 * never a hardcoded literal (hub footer / About / Login footers). */
fun liveVersionName(context: android.content.Context): String = try {
    val info = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.PackageInfoFlags.of(0),
        )
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0)
    }
    info.versionName ?: "?"
} catch (e: Exception) {
    "?"
}

fun liveVersionCode(context: android.content.Context): Long = try {
    val info = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.PackageInfoFlags.of(0),
        )
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0)
    }
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
        info.longVersionCode
    } else {
        @Suppress("DEPRECATION")
        info.versionCode.toLong()
    }
} catch (e: Exception) {
    0L
}

/** (v2.1.27 Fix 2) Optical-centring nudge for option-row titles —
 * see the `opticalCenterTitle` note on AccountRow. 1dp: the
 * direction (glyphs above the circle) is screenshot-proven on
 * v2.1.26; the exact magnitude needs on-phone screenshot proof —
 * do not grow it without one. */
private val OPTICAL_TITLE_NUDGE = 1.dp

@Composable
fun AccountRow(
    pal: AccountPalette,
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    // (v2.1.26 Fix 1) Selected-row highlight. Default off.
    // NOTE: `highlight` MUST stay before `trailing`: Kotlin binds a
    // trailing lambda to the LAST parameter.
    highlight: Boolean = false,
    // (v2.1.27 Fix 2) Optical centring for option-row titles.
    // MUST stay before `trailing` (same trailing-lambda rule).
    opticalCenterTitle: Boolean = false,
    subtitleMaxLines: Int = 1,
    // (v2.1.52) Explicit category tile; null derives it from the
    // title via accountRowTile. MUST stay before `trailing`.
    glyph: ZaynGlyph? = null,
    tile: Pair<Color, Color>? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    // (v2.1.52) The v2.1.51 hub row, everywhere: flat row inside a
    // grouped radius-26 list (no per-row card), colourful gradient
    // icon tile, 16sp Medium title, 13sp muted subtitle, faint
    // chevron. Selected rows take the chip gradient full-bleed;
    // the grouped container clips it to radius 26.
    val (rowGlyph, rowTile) = accountRowTile(title)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 70.dp)
            .then(
                if (highlight) Modifier.background(pal.gradientChipBrush())
                else Modifier,
            )
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 2.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZaynIconTile(glyph ?: rowGlyph, tile ?: rowTile, size = 46.dp)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = pal.text, fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold, letterSpacing = (-0.16).sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = if (opticalCenterTitle) Modifier.offset(y = OPTICAL_TITLE_NUDGE) else Modifier,
            )
            if (subtitle != null) {
                Text(
                    subtitle, color = pal.muted, fontSize = 12.8.sp, fontWeight = FontWeight.Medium, lineHeight = 16.sp,
                    maxLines = subtitleMaxLines, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        } else if (onClick != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                "\u203a", color = pal.faint, fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
    }
}

@Composable
fun AccountToggleRow(
    pal: AccountPalette, title: String, subtitle: String?, checked: Boolean,
    glyph: ZaynGlyph? = null, tile: Pair<Color, Color>? = null,
    subtitleMaxLines: Int = 1,
    onChange: (Boolean) -> Unit,
) {
    // (v2.1.39 settings wiring audit) Whole row toggles, not just
    // the switch — tapping the label used to do nothing. The
    // switch's own clickable consumes its tap, so no double toggle.
    AccountRow(pal, title, subtitle, onClick = { onChange(!checked) }, subtitleMaxLines = subtitleMaxLines, glyph = glyph, tile = tile) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (checked) "ON" else "OFF",
                style = pal.gradientMutedStyle(10.5.sp, FontWeight.ExtraBold, letterSpacing = 0.8.sp),
                modifier = Modifier.width(30.dp),
                textAlign = TextAlign.End,
            )
            Spacer(Modifier.width(8.dp))
        // (v2.1.25 full-app audit) Explicit Smoky colours: the bare
        // Switch rendered the M3 default theme primary (purple — no
        // custom MaterialTheme/colorScheme exists in the app), on every
        // Settings toggle. Checked track is the palette accent (amber
        // #fb923c in dark Smoky); unchecked stays M3 default, as on
        // the Providers switches.
        AccountGradientToggle(pal, checked, onChange = onChange)
        }
    }
}

@Composable
fun AccountSectionTitle(pal: AccountPalette, title: String) {
    Text(
        title.uppercase(),
        style = pal.gradientMutedStyle(12.sp, FontWeight.ExtraBold, letterSpacing = 1.4.sp),
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, top = 18.dp, bottom = 9.dp),
    )
}

@Composable
fun AccountPrimaryButton(pal: AccountPalette, text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // (Gradient look) Selected/primary gradient surface; disabled
    // falls to the track gradient with muted text (contrast kept).
    Box(
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (enabled) pal.gradientSelectedBrush() else pal.gradientTrackBrush(),
                RoundedCornerShape(999.dp),
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) pal.onAccent else pal.muted,
            fontSize = 15.5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun AccountSecondaryButton(pal: AccountPalette, text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(pal.gradientCardBrush(), RoundedCornerShape(999.dp))
            .border(
                1.dp,
                if (enabled) pal.muted.copy(alpha = 0.55f) else pal.muted.copy(alpha = 0.35f),
                RoundedCornerShape(999.dp),
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) pal.accentText else pal.muted, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun AccountDangerButton(pal: AccountPalette, text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(pal.gradientChipBrush(), RoundedCornerShape(999.dp))
            .border(
                1.dp,
                if (enabled) pal.muted.copy(alpha = 0.55f) else pal.muted.copy(alpha = 0.35f),
                RoundedCornerShape(999.dp),
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) pal.danger else pal.muted, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun ErrorText(pal: AccountPalette, text: String?, modifier: Modifier = Modifier) {
    if (!text.isNullOrBlank()) {
        Text(text, color = pal.danger, fontSize = 14.sp, modifier = modifier.fillMaxWidth().padding(vertical = 8.dp))
    }
}

@Composable
fun StatusText(pal: AccountPalette, text: String?, modifier: Modifier = Modifier) {
    if (!text.isNullOrBlank()) {
        Text(text, style = pal.gradientMutedStyle(14.sp), modifier = modifier.fillMaxWidth().padding(vertical = 8.dp))
    }
}

fun Modifier.accountContentWidth(formFactor: String): Modifier =
    if (formFactor == "phone") this.fillMaxWidth()
    else this.fillMaxWidth().widthIn(max = 720.dp)
