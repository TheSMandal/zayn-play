package app.netlify.zaynplay.ui.account

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * (v2.1.20) Frosted Glass — Settings design #12, from the v3 gallery
 * (settings-designs-20-v3.html, phone block class 'phone d12 glass').
 *
 * Tokens below are the gallery's EXACT dark values, verbatim:
 *  mesh --bg: radial-gradient(300px 200px at 18% 8%, #ff6b9d, transparent 70%),
 *    radial-gradient(320px 220px at 85% 28%, #4f46e5, transparent 70%),
 *    radial-gradient(280px 220px at 50% 92%, #06b6d4, transparent 70%), base #101018
 *  card glass rgba(255,255,255,.12); surfaces rgba(255,255,255,.10)
 *  ink #ffffff; muted #d6d6ea; accents #ff6b9d / #4f46e5; line rgba(255,255,255,.25)
 *  radii: rows card 20px, icon chip 14px, search pill 999px, nav 999px, avatar 50%
 *  art header ~150px, title 'Glass house' 30px white weight 900,
 *    subtitle 'See-through settings' #d6d6ea 13px
 *  sheet overlaps the header by -34px, top radius 28px
 *  avatar 96px circle, bg rgba(255,255,255,.18), border rgba(255,255,255,.45),
 *    white 'Z' 44px weight 900
 *  search placeholder 'Search settings... e.g. subtitles, colour, downloads'
 *  footer 'Zayn Play • v2.1.20'
 *
 * SCOPE: Settings ONLY. Nothing in this file is used by Login, Profile,
 * Downloads, Backup, Restore or Updater — those keep the standard
 * AccountLight/DarkPalette via AccountUiHost. The frosted colours are
 * delivered as an AccountPalette so the existing shared rows/cards
 * (AccountRow, AccountToggleRow, PickRow, ...) render unchanged in
 * behaviour, only re-coloured. No behaviour, row, label or flow changes.
 *
 * DARK / LIGHT: the gallery #12 is a dark concept. The light variant is
 * a faithful adaptation on the same tokens (light pastel mesh on a light
 * base, dark text on light glass). Which variant shows follows the app's
 * EXISTING theme mechanism — isSystemInDarkTheme(), the same call
 * AccountUiHost uses (driven by ThemePrefs / AppCompatDelegate night
 * mode from Settings > Look > Theme: System / Dark / Light). No new
 * theme mechanism is invented.
 *
 * CONTRAST (standing rule): dark text only on light glass, white text
 * only on darkened mesh (4.5+). Dark: white ink / #d6d6ea muted on the
 * dark mesh; pink accent #ff6b9d is light-on-dark. Light: #101018 ink /
 * #4a4a63 muted on white glass; indigo accent #4f46e5 (~6:1 on white).
 *
 * HONEST LIMITS (see REPORT.md parity list):
 *  - Compose has no CSS backdrop-filter. The "blur" is approximated:
 *    translucent glass over the mesh drawn behind it in the same tree,
 *    so the mesh shows through muted — the same frosted look, not a
 *    true backdrop blur.
 *  - The gallery's 5-item bottom nav (Home/Search/Library/Downloads/
 *    Settings) cannot be reproduced: the account UI has no Search or
 *    Library navigation seam, and a non-working button must never ship.
 *    The dock keeps the existing 4 working items, restyled as a glass
 *    pill (999px).
 *  - Native rows have no icons in v2.1.19, so no icon chips are added
 *    (inventing per-row icons would be a redesign, not a restyle).
 *  - Row dividers (1px line between rows) are not added: the shared
 *    AccountRow has no divider slot, and duplicating every row type
 *    for a divider would exceed the styling-only scope.
 */
data class FrostedTokens(
    val dark: Boolean,
    val meshBase: Color,
    val blobPink: Color,
    val blobIndigo: Color,
    val blobCyan: Color,
    val ink: Color,
    val muted: Color,
    val glassSurface: Color,
    val glassCard: Color,
    val line: Color,
    val accentPink: Color,
    val accentIndigo: Color,
    val avatarBg: Color,
    val avatarBorder: Color,
    val avatarText: Color,
)

@Composable
fun frostedTokens(): FrostedTokens {
    val dark = isSystemInDarkTheme()
    return if (dark) {
        FrostedTokens(
            dark = true,
            meshBase = Color(0xFF101018),
            blobPink = Color(0xFFFF6B9D),
            blobIndigo = Color(0xFF4F46E5),
            blobCyan = Color(0xFF06B6D4),
            ink = Color.White,
            muted = Color(0xFFD6D6EA),
            glassSurface = Color.White.copy(alpha = 0.10f),
            glassCard = Color.White.copy(alpha = 0.12f),
            line = Color.White.copy(alpha = 0.25f),
            accentPink = Color(0xFFFF6B9D),
            accentIndigo = Color(0xFF4F46E5),
            avatarBg = Color.White.copy(alpha = 0.18f),
            avatarBorder = Color.White.copy(alpha = 0.45f),
            avatarText = Color.White,
        )
    } else {
        // Light variant on the same tokens: pastel mesh on a light base,
        // dark text on light glass.
        FrostedTokens(
            dark = false,
            meshBase = Color(0xFFF2F3FA),
            blobPink = Color(0xFFFFC9DA),
            blobIndigo = Color(0xFFC9CBF7),
            blobCyan = Color(0xFFBDE9F2),
            ink = Color(0xFF101018),
            muted = Color(0xFF4A4A63),
            glassSurface = Color.White.copy(alpha = 0.60f),
            glassCard = Color.White.copy(alpha = 0.72f),
            line = Color(0xFF101018).copy(alpha = 0.12f),
            accentPink = Color(0xFFD81B60),
            accentIndigo = Color(0xFF4F46E5),
            avatarBg = Color(0xFF4F46E5).copy(alpha = 0.14f),
            avatarBorder = Color(0xFF4F46E5).copy(alpha = 0.35f),
            avatarText = Color(0xFF4F46E5),
        )
    }
}

/** The frosted colours as an AccountPalette, so shared Settings rows
 * render with them. bg is Transparent: the mesh is drawn behind the
 * screen (FrostedMeshBackground), never painted over. accent is the
 * pink (dark) / indigo (light) — the gallery's two accents; accentText
 * is the same colour, readable on glass in both modes. */
fun frostedSettingsPalette(tokens: FrostedTokens): AccountPalette =
    if (tokens.dark) {
        AccountPalette(
            bg = Color.Transparent,
            card = tokens.glassCard,
            text = tokens.ink,
            muted = tokens.muted,
            accent = tokens.accentPink,
            accentText = tokens.accentPink,
            danger = Color(0xFFEF5350),
            green = Color(0xFF22B05A),
            border = tokens.line,
        )
    } else {
        AccountPalette(
            bg = Color.Transparent,
            card = tokens.glassCard,
            text = tokens.ink,
            muted = tokens.muted,
            accent = tokens.accentIndigo,
            accentText = tokens.accentIndigo,
            danger = Color(0xFFD32F2F),
            green = Color(0xFF0A7A3A),
            border = tokens.line,
        )
    }

/** Gradient mesh background: base colour + the three gallery radial
 * blobs at 18%/8% (pink, 300x200), 85%/28% (indigo, 320x220) and
 * 50%/92% (cyan, 280x220), each fading to transparent at 70%. */
@Composable
fun FrostedMeshBackground(tokens: FrostedTokens, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize().background(tokens.meshBase)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            fun blob(cxF: Float, cyF: Float, rw: Dp, rh: Dp, color: Color) {
                val cx = w * cxF
                val cy = h * cyF
                val radius = maxOf(rw.toPx(), rh.toPx())
                val brush = Brush.radialGradient(
                    colors = listOf(color, Color.Transparent),
                    center = Offset(cx, cy),
                    radius = radius,
                )
                drawOval(
                    brush = brush,
                    topLeft = Offset(cx - rw.toPx(), cy - rh.toPx()),
                    size = Size(rw.toPx() * 2f, rh.toPx() * 2f),
                )
            }
            blob(0.18f, 0.08f, 150.dp, 100.dp, tokens.blobPink)
            blob(0.85f, 0.28f, 160.dp, 110.dp, tokens.blobIndigo)
            blob(0.50f, 0.92f, 140.dp, 110.dp, tokens.blobCyan)
        }
    }
}

/** One glass rows container (gallery radius 20px, 1px line border),
 * same call shape as AccountCard — Settings-only drop-in. */
@Composable
fun FrostedSettingsCard(pal: AccountPalette, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .background(pal.card, RoundedCornerShape(20.dp))
            .border(1.dp, pal.border, RoundedCornerShape(20.dp))
            .padding(16.dp),
    ) { content() }
}

/** Art header (~150px): Back / Home row over the mesh, big title
 * 'Glass house' 30px weight 900, subtitle 'See-through settings' 13px.
 * Callbacks are the hub's own — behaviour unchanged. */
@Composable
fun FrostedArtHeader(tokens: FrostedTokens, onBack: () -> Unit, onHome: (() -> Unit)? = null) {
    // Nav-link colour: pink on the dark mesh, indigo on light glass
    // (the gallery's two accents, each readable in its mode).
    val navColor = if (tokens.dark) tokens.accentPink else tokens.accentIndigo
    Column(
        modifier = Modifier.fillMaxWidth().height(150.dp)
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("‹ Back", color = navColor, fontSize = 16.sp) }
            Spacer(Modifier.weight(1f))
            if (onHome != null) {
                TextButton(onClick = onHome) { Text("Home", color = navColor, fontSize = 15.sp) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("Glass house", color = tokens.ink, fontSize = 30.sp, fontWeight = FontWeight.Black)
        Text("See-through settings", color = tokens.muted, fontSize = 13.sp)
    }
}

/** Centred profile avatar: 96px circle, gallery bg/border, initial
 * letter 44px weight 900. The profile photo is NOT rendered here:
 * v2.1.19 has no Compose image loader in :account-ui (photo is only a
 * "Photo added" text state in Login), so inventing one would exceed
 * the styling-only scope — the gallery's 'Z' initial is shown. */
@Composable
fun FrostedAvatar(tokens: FrostedTokens, initial: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(96.dp)
            .clip(CircleShape)
            .background(tokens.avatarBg)
            .border(1.dp, tokens.avatarBorder, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(initial, color = tokens.avatarText, fontSize = 44.sp, fontWeight = FontWeight.Black)
    }
}

/** Magnifier for the search pill, drawn with Canvas (no icon font or
 * new icon dependency — :account-ui ships no material-icons artifact,
 * and a text glyph risks a missing-glyph box on some devices). */
@Composable
fun FrostedSearchIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(18.dp)) {
        val stroke = 2.dp.toPx()
        val r = size.minDimension * 0.32f
        val c = Offset(size.width * 0.38f, size.height * 0.38f)
        drawCircle(
            color = color,
            radius = r,
            center = c,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
        )
        drawLine(
            color = color,
            start = Offset(c.x + r * 0.65f, c.y + r * 0.65f),
            end = Offset(size.width * 0.92f, size.height * 0.92f),
            strokeWidth = stroke,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
    }
}

/** Bottom dock as a glass pill (999px): the existing 4 working items
 * only — Home / Settings / Downloads / Profile-or-Sign-in — with the
 * same labels and callbacks as AccountDock. Search/Library are NOT
 * added: the account UI has no seam to open them, and a non-working
 * button must never ship. */
@Composable
fun FrostedDock(
    pal: AccountPalette,
    active: String,
    onHome: () -> Unit,
    onSettings: () -> Unit,
    onDownloads: () -> Unit,
    onLogin: () -> Unit,
    signedIn: Boolean,
) {
    Box(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(pal.card, RoundedCornerShape(999.dp))
                .border(1.dp, pal.border, RoundedCornerShape(999.dp))
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            FrostedDockItem(pal, "Home", active == "home", onHome)
            FrostedDockItem(pal, "Settings", active == "settings", onSettings)
            FrostedDockItem(pal, "Downloads", active == "downloads", onDownloads)
            FrostedDockItem(pal, if (signedIn) "Profile" else "Sign in", active == "profile" || active == "login", onLogin)
        }
    }
}

@Composable
private fun FrostedDockItem(pal: AccountPalette, label: String, active: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(
            label,
            color = if (active) pal.accentText else pal.muted,
            fontSize = 14.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
