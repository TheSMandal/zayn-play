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
import androidx.compose.ui.graphics.Color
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
    val card2: Color = Color(0xFF1E1E21),
    val faint: Color = Color(0xFF8E8E96),
)

val AccountLightPalette = AccountPalette(
    bg = Color(0xFFFFFFFF),
    card = Color(0xFFF4F4F6),
    text = Color(0xFF000000),
    muted = Color(0xFF4C4C54),
    accent = Color(0xFF000000),
    accentText = Color(0xFF000000),
    danger = Color(0xFF000000),
    green = Color(0xFF000000),
    border = Color(0xFFE0E0E5),
    onAccent = Color(0xFFFFFFFF),
    card2 = Color(0xFFECECEF),
    faint = Color(0xFF71717A),
)

val AccountDarkPalette = AccountPalette(
    bg = Color(0xFF000000),
    card = Color(0xFF161618),
    text = Color(0xFFFFFFFF),
    muted = Color(0xFFB5B5BC),
    accent = Color(0xFFFFFFFF),
    accentText = Color(0xFFFFFFFF),
    danger = Color(0xFFFFFFFF),
    green = Color(0xFFFFFFFF),
    border = Color(0xFF2A2A2F),
    onAccent = Color(0xFF000000),
)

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
                    .background(pal.card, androidx.compose.foundation.shape.CircleShape)
                    .border(1.dp, pal.border, androidx.compose.foundation.shape.CircleShape)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) { Text("\u2190", color = pal.text, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
        } else {
            Spacer(Modifier.width(42.dp))
        }
        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                title, color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle, color = pal.muted, fontSize = 12.5.sp,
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
fun AccountDivider(pal: AccountPalette) {
    Box(
        modifier = Modifier.fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp)
            .height(1.dp)
            .background(pal.border),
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (highlight) pal.card2 else Color.Transparent,
                RoundedCornerShape(14.dp),
            )
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(vertical = 13.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title, color = pal.text, fontSize = 15.sp,
                fontWeight = if (highlight) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = if (opticalCenterTitle) Modifier.offset(y = OPTICAL_TITLE_NUDGE) else Modifier,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle, color = pal.muted, fontSize = 13.sp, lineHeight = 18.sp,
                    maxLines = subtitleMaxLines, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        } else if (onClick != null) {
            // (v2.1.25 Fix 3) 19sp — the hub list-row chevron size.
            Text("›", color = pal.faint, fontSize = 19.sp)
        }
    }
}

@Composable
fun AccountToggleRow(pal: AccountPalette, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    AccountRow(pal, title, subtitle) {
        // (v2.1.25 full-app audit) Explicit Smoky colours: the bare
        // Switch rendered the M3 default theme primary (purple — no
        // custom MaterialTheme/colorScheme exists in the app), on every
        // Settings toggle. Checked track is the palette accent (amber
        // #fb923c in dark Smoky); unchecked stays M3 default, as on
        // the Providers switches.
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = pal.accent,
                checkedThumbColor = pal.onAccent,
                checkedBorderColor = Color.Transparent,
                uncheckedTrackColor = pal.border,
                uncheckedThumbColor = pal.faint,
                uncheckedBorderColor = Color.Transparent,
                disabledCheckedTrackColor = pal.muted,
                disabledCheckedThumbColor = pal.card,
                disabledUncheckedTrackColor = pal.card,
                disabledUncheckedThumbColor = pal.muted,
                disabledUncheckedBorderColor = pal.muted,
            ),
        )
    }
}

@Composable
fun AccountSectionTitle(pal: AccountPalette, title: String) {
    Text(
        title.uppercase(),
        color = pal.faint, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
        letterSpacing = 1.4.sp,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, top = 18.dp, bottom = 9.dp),
    )
}

@Composable
fun AccountPrimaryButton(pal: AccountPalette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        // Explicit disabled colours: M3 defaults put black onAccent
        // text on a near-black disabled container in Dark (owner
        // screenshot: "Testing..."/"Add" near-invisible).
        colors = ButtonDefaults.buttonColors(
            containerColor = pal.accent, contentColor = pal.onAccent,
            disabledContainerColor = pal.border, disabledContentColor = pal.muted,
        ),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun AccountSecondaryButton(pal: AccountPalette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        border = BorderStroke(1.dp, if (enabled) pal.muted.copy(alpha = 0.55f) else pal.muted.copy(alpha = 0.35f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = pal.text, disabledContentColor = pal.muted),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text, color = if (enabled) pal.accentText else pal.muted, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun AccountDangerButton(pal: AccountPalette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        border = BorderStroke(1.dp, if (enabled) pal.muted.copy(alpha = 0.55f) else pal.muted.copy(alpha = 0.35f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = pal.text, disabledContentColor = pal.muted),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text, color = if (enabled) pal.danger else pal.muted, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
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
        Text(text, color = pal.muted, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
    }
}

fun Modifier.accountContentWidth(formFactor: String): Modifier =
    if (formFactor == "phone") this.fillMaxWidth()
    else this.fillMaxWidth().widthIn(max = 720.dp)
