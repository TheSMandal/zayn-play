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
 * Light keeps its existing standard palette (the app is always dark
 * since v2.1.23 Fix 16 — ThemePrefs forces MODE_NIGHT_YES — so the
 * light values never render; they are not re-invented here).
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
    val onAccent: Color = Color(0xFF000000),
    // (Settings redesign preview) card2 = icon-tile/chip surface,
    // faint = section titles/chevrons.
    val card2: Color = Color(0xFF26262C),
    val faint: Color = Color(0xFF6E6E76),
    // (Gradient look) Which preview token set the brushes below use.
    val dark: Boolean = true,
)

val AccountLightPalette = AccountPalette(
    bg = Color(0xFFECECF0),
    card = Color(0xFFF7F7FA),
    text = Color(0xFF101013),
    muted = Color(0xFF5C5C64),
    accent = Color(0xFF141417),
    accentText = Color(0xFF101013),
    danger = Color(0xFF101013),
    green = Color(0xFF101013),
    border = Color(0xFF101013).copy(alpha = 0.12f),
    onAccent = Color(0xFFFFFFFF),
    card2 = Color(0xFFE7E7EC),
    faint = Color(0xFF9A9AA2),
    dark = false,
)

val AccountDarkPalette = AccountPalette(
    bg = Color(0xFF060607),
    card = Color(0xFF19191D),
    text = Color(0xFFF5F5F7),
    muted = Color(0xFFA7A7AE),
    accent = Color(0xFFDEDEE4),
    accentText = Color(0xFFFFFFFF),
    danger = Color(0xFFF5F5F7),
    green = Color(0xFFF5F5F7),
    border = Color.White.copy(alpha = 0.13f),
    onAccent = Color(0xFF0A0A0B),
    card2 = Color(0xFF26262C),
    faint = Color(0xFF6E6E76),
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

fun AccountPalette.gradientBgBrush(): Brush = cachedBrush("gradientBgBrush") { Brush.linearGradient(
    0.0f to if (dark) Color(0xFF1B1B1F) else Color(0xFFFFFFFF),
    0.52f to if (dark) Color(0xFF060607) else Color(0xFFECECF0),
    1.0f to if (dark) Color(0xFF111114) else Color(0xFFF7F7FA),
    start = Offset.Zero, end = Offset.Infinite,
) }

fun AccountPalette.gradientCardBrush(): Brush = cachedBrush("gradientCardBrush") { Brush.linearGradient(
    0.0f to if (dark) Color(0xFF2E2E34) else Color(0xFFFFFFFF),
    0.58f to if (dark) Color(0xFF19191D) else Color(0xFFEDEDF1),
    1.0f to if (dark) Color(0xFF232329) else Color(0xFFF7F7FA),
    start = Offset.Zero, end = Offset.Infinite,
) }

fun AccountPalette.gradientChipBrush(): Brush = cachedBrush("gradientChipBrush") { Brush.linearGradient(
    listOf(
        if (dark) Color(0xFF26262C) else Color(0xFFFFFFFF),
        if (dark) Color(0xFF151518) else Color(0xFFE7E7EC),
    ),
    start = Offset.Zero, end = Offset.Infinite,
) }

fun AccountPalette.gradientSelectedBrush(): Brush = cachedBrush("gradientSelectedBrush") { Brush.linearGradient(
    0.0f to if (dark) Color(0xFFFFFFFF) else Color(0xFF3A3A41),
    0.55f to if (dark) Color(0xFFDEDEE4) else Color(0xFF141417),
    1.0f to if (dark) Color(0xFFA9A9B3) else Color(0xFF000000),
    start = Offset.Zero, end = Offset.Infinite,
) }

fun AccountPalette.gradientTrackBrush(): Brush = cachedBrush("gradientTrackBrush") { Brush.linearGradient(
    listOf(
        if (dark) Color(0xFF3A3A41) else Color(0xFFD7D7DE),
        if (dark) Color(0xFF1D1D21) else Color(0xFFECECF0),
    ),
    start = Offset.Zero, end = Offset.Infinite,
) }

/** Conic profile-picture ring (preview .ava). */
fun AccountPalette.gradientRingBrush(): Brush = cachedBrush("gradientRingBrush") { Brush.sweepGradient(
    if (dark) {
        listOf(Color(0xFFFFFFFF), Color(0xFF8A8A93), Color(0xFF2C2C31), Color(0xFFD9D9DE), Color(0xFFFFFFFF))
    } else {
        listOf(Color(0xFF101013), Color(0xFF8A8A93), Color(0xFFE3E3E8), Color(0xFF3A3A41), Color(0xFF101013))
    },
) }

fun AccountPalette.gradientHeadingBrush(): Brush = cachedBrush("gradientHeadingBrush") { Brush.verticalGradient(
    0.0f to if (dark) Color(0xFFFFFFFF) else Color(0xFF050506),
    0.55f to if (dark) Color(0xFFD9D9DE) else Color(0xFF2C2C31),
    1.0f to if (dark) Color(0xFF8F8F98) else Color(0xFF76767F),
) }

fun AccountPalette.gradientMutedBrush(): Brush = cachedBrush("gradientMutedBrush") { Brush.verticalGradient(
    listOf(
        if (dark) Color(0xFFC9C9CF) else Color(0xFF4A4A52),
        if (dark) Color(0xFF8A8A92) else Color(0xFF8A8A93),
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
        modifier = Modifier.size(width = 52.dp, height = 32.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (checked && enabled) pal.gradientSelectedBrush() else pal.gradientTrackBrush(),
                RoundedCornerShape(999.dp),
            )
            .border(1.dp, pal.border, RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier.size(24.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(
                    Brush.linearGradient(
                        when {
                            checked && pal.dark -> listOf(Color(0xFF4A4A53), Color(0xFF141417), Color(0xFF000000))
                            checked -> listOf(Color(0xFFFFFFFF), Color(0xFFCFCFD7), Color(0xFFA9A9B3))
                            pal.dark -> listOf(Color(0xFF8A8A93), Color(0xFF55555E), Color(0xFF3C3C44))
                            else -> listOf(Color(0xFFFFFFFF), Color(0xFFCFCFD7), Color(0xFFA9A9B3))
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
                .clip(RoundedCornerShape(24.dp))
                .background(pal.gradientCardBrush(), RoundedCornerShape(24.dp))
                .border(1.dp, pal.border, RoundedCornerShape(24.dp))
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

/** Logo Design 40 "TV Orbit Clean" (owner pick 2026-12-16,
 * with text), transparent: ic_logo_mark resolves by mode —
 * WHITE artwork in Dark (drawable-night), BLACK artwork in
 * Light — same rule as Home and splash. No tile, circle,
 * clip or border; it blends into the screen background. */
@Composable
fun AccountGradientLogo(pal: AccountPalette, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    androidx.compose.foundation.Image(
        painter = androidx.compose.ui.res.painterResource(
            app.netlify.zaynplay.accountui.R.drawable.ic_logo_mark,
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
    // title + muted subtitle, balanced 42dp side slots.
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Box(
                modifier = Modifier.size(42.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(pal.gradientChipBrush(), androidx.compose.foundation.shape.CircleShape)
                    .border(1.dp, pal.border, androidx.compose.foundation.shape.CircleShape)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) { Text("\u2190", color = pal.text, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
        } else {
            Spacer(Modifier.width(42.dp))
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
        Spacer(Modifier.width(42.dp))
    }
}

/** (v2.1.29 S1) 1dp divider between rows inside a settings card,
 * inset to the row title start (card padding 16 + row padding 8). */
@Composable
fun AccountDivider(pal: AccountPalette, inset: Dp? = null) {
    // (v2.1.51) Grouped Settings list: hairline inset past the
    // icon tile. Callers without an inset keep the old gap.
    if (inset == null) {
        Spacer(Modifier.height(0.dp))
    } else {
        Box(
            modifier = Modifier.fillMaxWidth().padding(start = inset)
                .height(1.dp).background(pal.border),
        )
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
    // (v2.1.26 Fix 1) Selected-row highlight: accent-tinted
    // background + bold title. Default off — existing call sites
    // are unchanged. NOTE: `highlight` MUST stay before `trailing`:
    // Kotlin binds a trailing lambda to the LAST parameter, so a
    // Boolean after `trailing` broke every trailing-lambda call
    // site (CI run 47573975608: 11 errors in account-ui).
    highlight: Boolean = false,
    // (v2.1.27 Fix 2) Optical centring for rows whose trailing is a
    // SelectionIndicator (option-list rows). The Row already centres
    // the title's line box and the 24dp circle geometrically
    // (CenterVertically, row height = 24dp) — the visible offset is
    // optical, inside the line box: the glyphs' visual mass sits a
    // bit ABOVE the line-box centre (font padding + tall-ascender
    // scripts — Bengali/Devanagari headline and matra — with
    // descender space the glyphs never use), so the name renders
    // above its circle. A 1dp downward nudge on the title puts the
    // glyphs' visual centre on the circle's centre. `offset` (not
    // padding) so the shift is exact and the row height is
    // untouched. Default off — only option rows pass true, via
    // OptionRow in SettingsScreens.kt. NOTE: like `highlight`, this
    // MUST stay before `trailing` (same trailing-lambda rule).
    opticalCenterTitle: Boolean = false,
    subtitleMaxLines: Int = 1,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .defaultMinSize(minHeight = 70.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(
                if (highlight) pal.gradientChipBrush() else pal.gradientCardBrush(),
                RoundedCornerShape(20.dp),
            )
            .border(1.dp, if (highlight) pal.accent else pal.border, RoundedCornerShape(20.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(vertical = 13.dp, horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = pal.gradientHeadingStyle(
                    15.sp, FontWeight.ExtraBold,
                ),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = if (opticalCenterTitle) Modifier.offset(y = OPTICAL_TITLE_NUDGE) else Modifier,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle, style = pal.gradientMutedStyle(12.sp, lineHeight = 16.sp),
                    maxLines = subtitleMaxLines, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        } else if (onClick != null) {
            // (v2.1.25 Fix 3) 19sp — the hub list-row chevron size.
            Text("›", style = pal.gradientMutedStyle(19.sp))
        }
    }
}

@Composable
fun AccountToggleRow(pal: AccountPalette, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    // (v2.1.39 settings wiring audit) Whole row toggles, not just
    // the switch — tapping the label used to do nothing. The
    // switch's own clickable consumes its tap, so no double toggle.
    AccountRow(pal, title, subtitle, onClick = { onChange(!checked) }) {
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
fun AccountPrimaryButton(pal: AccountPalette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    // (Gradient look) Selected/primary gradient surface; disabled
    // falls to the track gradient with muted text (contrast kept).
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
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
fun AccountSecondaryButton(pal: AccountPalette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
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
fun AccountDangerButton(pal: AccountPalette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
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
fun ErrorText(pal: AccountPalette, text: String?) {
    if (!text.isNullOrBlank()) {
        Text(text, color = pal.danger, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
    }
}

@Composable
fun StatusText(pal: AccountPalette, text: String?) {
    if (!text.isNullOrBlank()) {
        Text(text, style = pal.gradientMutedStyle(14.sp), modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
    }
}

fun Modifier.accountContentWidth(formFactor: String): Modifier =
    if (formFactor == "phone") this.fillMaxWidth()
    else this.fillMaxWidth().widthIn(max = 720.dp)
