package app.netlify.zaynplay.ui.account

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import app.netlify.zaynplay.ui.home.GlassSpring
import app.netlify.zaynplay.ui.home.GlassThemes
import app.netlify.zaynplay.ui.home.glassBrush
import app.netlify.zaynplay.ui.home.glassSheetBrush
import app.netlify.zaynplay.ui.home.glassSurface
import app.netlify.zaynplay.ui.home.inkSurface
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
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

// (TEST Liquid Glass) Both legacy palette names now resolve to
// the chosen glass theme (5 Dark + 5 Dim Light, Settings picker).
fun glassAccountPalette(): AccountPalette {
    val t = app.netlify.zaynplay.ui.home.GlassThemes.current
    return AccountPalette(
        bg = t.bg2, card = t.card2, text = t.ink, muted = t.muted,
        accent = t.accent2,
        accentText = if (t.dark) t.accent1 else t.accent2,
        danger = if (t.dark) Color(0xFFFF453A) else Color(0xFFD70015), green = Color(0xFF30D158), border = t.line,
        onAccent = t.onAccent, card2 = t.chip1, faint = t.faint,
        dark = t.dark,
    )
}
val AccountLightPalette: AccountPalette get() = glassAccountPalette()
val AccountDarkPalette: AccountPalette get() = glassAccountPalette()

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
    gradientBrushCache.getOrPut("$kind|${app.netlify.zaynplay.ui.home.GlassThemes.currentId}|${hashCode()}") { make() }

fun AccountPalette.gradientBgBrush(): Brush = cachedBrush("gradientBgBrush") { Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)) }

fun AccountPalette.gradientCardBrush(): Brush = glassBrush()

fun AccountPalette.gradientChipBrush(): Brush = glassBrush()

fun AccountPalette.gradientSelectedBrush(): Brush = cachedBrush("gradientSelectedBrush") { Brush.linearGradient(
    0.0f to app.netlify.zaynplay.ui.home.GlassThemes.current.accent1,
    1.0f to app.netlify.zaynplay.ui.home.GlassThemes.current.accent2,
    start = Offset.Zero, end = Offset.Infinite,
) }

fun AccountPalette.gradientTrackBrush(): Brush = cachedBrush("gradientTrackBrush") { Brush.linearGradient(listOf(Color(0xFF787880).copy(alpha = 0.35f), Color(0xFF787880).copy(alpha = 0.35f))) }

/** Conic profile-picture ring (preview .ava). */
fun AccountPalette.gradientRingBrush(): Brush = cachedBrush("gradientRingBrush") { Brush.sweepGradient(
    with(app.netlify.zaynplay.ui.home.GlassThemes.current) { listOf(accent1, accent2, card2, accent1, accent2) },
) }

fun AccountPalette.gradientHeadingBrush(): Brush = SolidColor(GlassThemes.current.ink)

fun AccountPalette.gradientMutedBrush(): Brush = SolidColor(GlassThemes.current.muted)

fun AccountPalette.gradientHeadingStyle(
    fontSize: TextUnit, fontWeight: FontWeight = FontWeight.Normal,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
): TextStyle = TextStyle(
    color = GlassThemes.current.ink, fontSize = fontSize,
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

@Composable
fun AccountGradientToggle(
    pal: AccountPalette, checked: Boolean, enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    // (Liquid Glass v6) iOS toggle exact: 51x31, on #30D158,
    // off rgba(120,120,128,.35), white knob 27 + shadow, spring slide.
    val track by animateColorAsState(
        when {
            checked && enabled -> Color(0xFF30D158)
            checked -> Color(0xFF30D158).copy(alpha = 0.45f)
            else -> Color(0xFF787880).copy(alpha = 0.35f)
        },
        tween(350, easing = GlassSpring), label = "iosToggleTrack",
    )
    val knobX by animateDpAsState(
        if (checked) 22.dp else 2.dp,
        tween(450, easing = GlassSpring), label = "iosToggleKnob",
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
    // (Liquid Glass v6) Sheet: glassSheetBrush, radius 38, grabber.
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismissRequest) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .shadow(24.dp, RoundedCornerShape(38.dp), clip = false)
                .clip(RoundedCornerShape(38.dp))
                .background(glassSheetBrush(), RoundedCornerShape(38.dp))
                .border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(38.dp))
                .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.size(width = 44.dp, height = 5.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(pal.muted.copy(alpha = 0.45f), RoundedCornerShape(999.dp)),
            )
            Spacer(Modifier.height(18.dp))
            Column(modifier = Modifier.fillMaxWidth()) {
                title()
                Spacer(Modifier.height(12.dp))
                text()
            }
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

/**
 * (Liquid Glass v6) True while composing inside a grouped glass
 * list: AccountRow then renders as a FLAT iOS row (no nested glass
 * card, no border, no shadow) and AccountDivider draws the
 * hairline between rows. Outside a group, AccountRow keeps its
 * standalone glass-card form, so non-Settings call sites (the
 * Profiles toggles) are unchanged.
 */
val LocalGroupedAccountRows =
    androidx.compose.runtime.staticCompositionLocalOf { false }

/** (Liquid Glass v6) Grouped list container: ONE glass list,
 *  radius 26. With [flatRows] the content sits edge to edge and
 *  rows are flat with hairline dividers (iOS Settings); without
 *  it the legacy 6dp inset is kept for the Downloads / Backup /
 *  Updater groups, whose content pads itself. */
@Composable
fun AccountGlassGroup(
    pal: AccountPalette,
    modifier: Modifier = Modifier,
    sideMargin: androidx.compose.ui.unit.Dp = 16.dp,
    flatRows: Boolean = false,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .padding(horizontal = sideMargin, vertical = 6.dp)
            .fillMaxWidth()
            .glassSurface(RoundedCornerShape(26.dp), elevation = 16.dp)
            .then(
                if (flatRows) Modifier.padding(vertical = 4.dp)
                else Modifier.padding(6.dp),
            ),
    ) {
        if (flatRows) {
            androidx.compose.runtime.CompositionLocalProvider(
                LocalGroupedAccountRows provides true,
            ) { content() }
        } else {
            content()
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
                modifier = Modifier.size(44.dp)
                    .glassSurface(CircleShape, elevation = 10.dp)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) { Text("\u2190", color = pal.text, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
        } else {
            Spacer(Modifier.width(44.dp))
        }
        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                title, style = pal.gradientHeadingStyle(22.sp, FontWeight.Bold),
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle, style = pal.gradientMutedStyle(13.sp),
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.width(44.dp))
    }
}

/** (Liquid Glass v6) Hairline separator between flat rows in a
 * grouped list, inset from the left to the row title start
 * (16dp; the hub passes 60dp so it starts after the icon tile)
 * and running to the right edge, iOS-style. */
@Composable
fun AccountDivider(
    pal: AccountPalette,
    inset: androidx.compose.ui.unit.Dp = 16.dp,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = inset)
            .height(1.dp)
            .background(
                if (pal.dark) Color.White.copy(alpha = 0.14f)
                else Color.Black.copy(alpha = 0.12f),
            ),
    )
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
    // (Liquid Glass v6) Inside a grouped list the row is flat:
    // ~56dp, 16dp side padding, no nested glass card/border/shadow;
    // a selected row is a soft accent tint across the full width.
    // Outside a group it keeps the standalone glass card.
    val grouped = LocalGroupedAccountRows.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (grouped) {
                    Modifier
                        .defaultMinSize(minHeight = 56.dp)
                        .then(
                            if (highlight) {
                                Modifier.background(
                                    GlassThemes.current.accent2.copy(
                                        alpha = if (pal.dark) 0.18f else 0.12f,
                                    ),
                                )
                            } else {
                                Modifier
                            },
                        )
                } else {
                    Modifier
                        .padding(bottom = 6.dp)
                        .defaultMinSize(minHeight = 52.dp)
                        .glassSurface(RoundedCornerShape(20.dp), elevation = 8.dp)
                        .then(
                            if (highlight) Modifier.border(2.dp, GlassThemes.current.accent2, RoundedCornerShape(20.dp))
                            else Modifier,
                        )
                },
            )
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(
                vertical = if (grouped) 8.dp else 10.dp,
                horizontal = if (grouped) 16.dp else 12.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = pal.text, fontSize = 16.sp,
                fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = if (opticalCenterTitle) Modifier.offset(y = OPTICAL_TITLE_NUDGE) else Modifier,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle, color = pal.muted, fontSize = 13.sp, lineHeight = 17.sp,
                    maxLines = subtitleMaxLines, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        } else if (onClick != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                "\u203a", color = pal.faint, fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun AccountToggleRow(pal: AccountPalette, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    // (v2.1.39 settings wiring audit) Whole row toggles, not just
    // the switch — tapping the label used to do nothing. The
    // switch's own clickable consumes its tap, so no double toggle.
    AccountRow(pal, title, subtitle, onClick = { onChange(!checked) }) {
        // (Liquid Glass v6) iOS toggle only — no ON/OFF label; the
        // switch's own clickable consumes its tap, so no double
        // toggle with the row's.
        AccountGradientToggle(pal, checked, onChange = onChange)
    }
}

@Composable
fun AccountSectionTitle(pal: AccountPalette, title: String) {
    // (Liquid Glass v6) Small-caps muted section header, aligned
    // with the grouped rows' title start.
    Text(
        title.uppercase(),
        color = pal.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
    )
}

@Composable
fun AccountPrimaryButton(pal: AccountPalette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    // (Liquid Glass v6) Primary: ink pill 52, onInk text.
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .then(
                if (enabled) Modifier.inkSurface(RoundedCornerShape(999.dp))
                else Modifier.glassSurface(RoundedCornerShape(999.dp), elevation = 6.dp),
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) GlassThemes.current.onInk else pal.muted,
            fontSize = 15.5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun AccountSecondaryButton(pal: AccountPalette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    // (Liquid Glass v6) Secondary: glass pill 52.
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .glassSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) pal.text else pal.muted, fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun AccountDangerButton(pal: AccountPalette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .glassSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) pal.danger else pal.muted, fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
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
