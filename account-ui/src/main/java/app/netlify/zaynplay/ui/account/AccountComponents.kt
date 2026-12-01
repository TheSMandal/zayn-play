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
 * palette pattern (hardcoded Home tokens). Dark mode (standing rule):
 * pure black (#000000) backgrounds/cards and white main text, but the
 * UI's coloured text/icon/accent colours from light mode stay
 * coloured in dark mode.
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
    bg = Color(0xFF000000),
    card = Color(0xFF000000),
    text = Color.White,
    muted = Color(0xFFB0B0B0),
    accent = Color(0xFF22B05A),
    accentText = Color(0xFF4ADE80),
    danger = Color(0xFFEF5350),
    green = Color(0xFF22B05A),
    border = Color(0xFF333333),
)

@Composable
fun accountPalette(): AccountPalette =
    if (isSystemInDarkTheme()) AccountDarkPalette else AccountLightPalette

/** Content width: full on phone, centred 720dp on tablet/TV. */
fun contentWidthModifier(formFactor: String): Modifier =
    if (formFactor == "phone") Modifier.fillMaxWidth()
    else Modifier.fillMaxWidth().padding(horizontal = 24.dp)

/** Settings sub-page header: back + title (+ Home).
 * (v2.1.23) `statusBarsPadding()`: sub-pages put this header first
 * in a full-size Column at y=0 under the edge-to-edge status bar, so
 * the bare 12px vertical padding put the header inside the
 * status-bar area. (v2.1.23 Fix 6 refinement: Home-aligned) top is
 * 10dp so the header content starts at statusBar + 10dp, exactly
 * Home's AppBar top; bottom stays 12dp, horizontal stays 16dp. */
@Composable
fun AccountHeader(pal: AccountPalette, title: String, onBack: () -> Unit, onHome: (() -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onBack) { Text("‹ Back", color = pal.accentText, fontSize = 16.sp) }
        Text(
            title,
            color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        if (onHome != null) {
            TextButton(onClick = onHome) { Text("Home", color = pal.accentText, fontSize = 15.sp) }
        }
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

@Composable
fun AccountRow(
    pal: AccountPalette,
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = pal.muted, fontSize = 13.sp)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        } else if (onClick != null) {
            Text("›", color = pal.muted, fontSize = 20.sp)
        }
    }
}

@Composable
fun AccountToggleRow(pal: AccountPalette, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    AccountRow(pal, title, subtitle) {
        Switch(checked = checked, onCheckedChange = onChange)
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
