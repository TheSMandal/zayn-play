package app.netlify.zaynplay.ui.account

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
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
)

val AccountLightPalette = AccountPalette(
    bg = Color(0xFFF2F3F7),
    card = Color.White,
    text = Color(0xFF111111),
    muted = Color(0xFF666666),
    accent = Color(0xFF22B05A),
    accentText = Color(0xFF0A7A3A),
    danger = Color(0xFFD32F2F),
    green = Color(0xFF22B05A),
    border = Color(0xFFE0E0E0),
)

val AccountDarkPalette = AccountPalette(
    bg = Color.Transparent,
    card = Color.White.copy(alpha = 0.06f),
    text = Color(0xFFF5F5F4),
    muted = Color(0xFFB8B8C4),
    accent = Color(0xFFFB923C),
    accentText = Color(0xFFFB923C),
    danger = Color(0xFFEF5350),
    green = Color(0xFF4ADE80),
    border = Color.White.copy(alpha = 0.14f),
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
fun AccountHeader(pal: AccountPalette, title: String) {
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
    }
}

@Composable
fun AccountCard(pal: AccountPalette, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .background(pal.card, RoundedCornerShape(14.dp))
            .padding(16.dp),
    ) { content() }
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
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (highlight) pal.accent.copy(alpha = 0.12f) else Color.Transparent,
                RoundedCornerShape(10.dp),
            )
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(vertical = 10.dp, horizontal = if (highlight) 8.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title, color = pal.text, fontSize = 16.sp,
                fontWeight = if (highlight) FontWeight.Bold else FontWeight.Medium,
                modifier = if (opticalCenterTitle) Modifier.offset(y = OPTICAL_TITLE_NUDGE) else Modifier,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = pal.muted, fontSize = 13.sp)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        } else if (onClick != null) {
            // (v2.1.25 Fix 3) 19sp — the hub list-row chevron size.
            Text("›", color = pal.muted, fontSize = 19.sp)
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
                checkedThumbColor = Color.White,
                checkedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
fun AccountSectionTitle(pal: AccountPalette, title: String) {
    Text(
        title,
        color = pal.accentText, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
fun AccountPrimaryButton(pal: AccountPalette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = pal.accent, contentColor = Color.White),
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(12.dp),
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun AccountSecondaryButton(pal: AccountPalette, text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(12.dp),
    ) { Text(text, color = pal.accentText, fontSize = 15.sp) }
}

@Composable
fun AccountDangerButton(pal: AccountPalette, text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(12.dp),
    ) { Text(text, color = pal.danger, fontSize = 15.sp) }
}

/** Bottom dock on Account roots (Settings hub / Downloads / Login),
 * mirroring the Browse dock shape: Home / Settings / Downloads. */
@Composable
fun AccountDock(
    pal: AccountPalette,
    active: String,
    onHome: () -> Unit,
    onSettings: () -> Unit,
    onDownloads: () -> Unit,
    onLogin: () -> Unit,
    signedIn: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(pal.card)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        DockItem(pal, "Home", active == "home", onHome)
        DockItem(pal, "Settings", active == "settings", onSettings)
        DockItem(pal, "Downloads", active == "downloads", onDownloads)
        DockItem(pal, if (signedIn) "Profile" else "Sign in", active == "profile" || active == "login", if (signedIn) onLogin else onLogin)
    }
}

@Composable
private fun DockItem(pal: AccountPalette, label: String, active: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(
            label,
            color = if (active) pal.accentText else pal.muted,
            fontSize = 14.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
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
