package app.netlify.zaynplay.ui.account

import app.netlify.zaynplay.ui.home.ZaynI18n

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynGlyphIcon
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (Phase 5B) Hero Poster login restyle — gallery design #1, 100% exact.
 * Source: workspace/zaynplay-build/cloud/auth-pages-20-v2.html, section 1
 * "Hero Poster" (`.v-hero` + shared `.phone.flush` / `.pad` / `.btn` /
 * `.btn.ghost` / `.ptitle` / `label.f` / `input.f` / `.hint` / `.switch` /
 * `.photo` / `.sex` / `.otp` rules). Every value below is copied from that
 * CSS, not reinterpreted: poster gradient #ff5147 -> #E8261C -> #b3000c
 * (135deg, stops 0/50/100%), poster padding 36/24/28px, logo 96px, name
 * 26px bold, tagline 11px / 3px letter-spacing / bold, poster line 14px
 * (margin-top 14px), form pad 28px/24px, ptitle 18px bold (margin-bottom
 * 18px), labels 13px bold (margin 14px 0 6px), fields 12px/14px padding,
 * 12px radius, 15px text, buttons 13px padding, 12px radius, 15px bold,
 * margin-top 16px, hint 12px/18px line-height, switch 13px (margin-top
 * 16px), photo tile 56px dashed circle, sex options 11px padding, 10px
 * radius, OTP boxes 12px padding, 22px bold, 10px radius, 8px gap.
 *
 * Dark/light tokens are the gallery :root values (NOT the shared
 * AccountPalette greens — AccountComponents.kt is untouched, so the
 * other Account screens keep their exact colours):
 *   dark:  page #0A0A0F, field #0A0A0F, field-bd #26262F, text #FFFFFF,
 *          muted #A7A7B3, red-text #FF6B61, ok #4ADE80
 *   light: page #F2F3F5, field #F2F3F5, field-bd #D1D5DB, text #14141C,
 *          muted #4B5563, red-text #C81E14, ok #15803D
 *   primary red #E8261C both modes (white button text, 4.44:1 — accepted,
 *   same as the approved v1 palette). All other text 4.5+.
 *
 * Behaviour is UNCHANGED: same auth flow, same OTP logic, same bridge
 * calls, same boot routing, same double-back-to-exit (system Back).
 * Only the visuals of the 4 login screens (Welcome/Login/Signup/OTP)
 * are restyled. The logo is ic_logo_mark (logo preview design 28
 * "White Teal TV", owner pick 2026-12-18, transparent inside
 * the app, same in Dark/Light).
 *
 * Deliberate, owner-visible deviations from the static gallery mock
 * (the mock is a fixed-height card; a real phone is not):
 *  1. Welcome content is CENTRED vertically (owner rule, 2026-12-01):
 *     the whole poster+form block sits in the middle of the screen,
 *     not pinned to the top. Login/Signup/OTP stay top-aligned.
 *  2. Status-bar + navigation-bar insets are respected
 *     (statusBarsPadding/navigationBarsPadding): MainActivity sets
 *     edge-to-edge (setDecorFitsSystemWindows false), so without this
 *     the header renders under the status bar (owner screenshot
 *     1000202591_0_qqb7.jpg). The poster therefore starts one status
 *     bar below the screen top, then its 36px padding.
 *  3. No on-screen "Back" button (the gallery has none): system Back
 *     still double-backs to exit in boot-login mode. This also removes
 *     the double-tap exit path the owner hit on the Phase-5A Welcome
 *     screen. The onBack parameter is kept (unused) so AccountUiHost
 *     needs no change.
 *  4. Error / busy lines are kept (functional, not depicted in the
 *     static mock): error in the gallery red-text, status in muted.
 *  5. Sex defaults to "male" (LoginUiState default) — the gallery
 *     sample shows Male selected, so this matches with no change.
 *  6. OTP hint reads "Code sent to <email> • Expires in 10 minutes"
 *     (gallery wording; the 10-minute expiry is the gallery's claim,
 *     not re-verified against the server here).
 *  7. Verify stays disabled while failed/verifying or the code is
 *     short (pre-existing rule, audit §3.1); disabled = 50% alpha.
 *  8. The photo-ADDED state has no gallery equivalent (the mock only
 *     shows the empty tile): it keeps "Photo added" + Remove, restyled.
 */

/** Hero Poster tokens (gallery :root), per theme.
 * (v2.1.22) Dark mode is re-skinned to Smoky Noir per preview phone
 * 8: page #0a0a0f + ember mesh, fields glass rgba(255,255,255,.06)
 * with a rgba(255,255,255,.16) border, ink #f5f5f4, muted #b8b8c4,
 * switch-link accent #fb923c. The CTA stays solid red #E8261C
 * (preview `.cta`) and the poster gradient becomes the preview's
 * ember gradient (see HeroPoster). Light mode keeps the gallery's
 * exact light tokens — the preview is dark-only, so no light Smoky
 * tokens are invented. */
private data class HeroPalette(
    val pageBg: Color,
    val field: Color,
    val fieldBd: Color,
    val text: Color,
    val muted: Color,
    val redText: Color,
    val accent: Color,
    val ok: Color,
    // (v2.1.30 B&W) CTA pill + its text (white/black in dark,
    // black/white in light).
    val cta: Color,
    val onCta: Color,
    val dark: Boolean,
)

private val HeroRed = Color(0xFF262626) // (v2.1.30 B&W) legacy name, grey now

private fun heroPalette(dark: Boolean): HeroPalette =
    // (Gradient look) Preview tokens; flat fields are mid stops,
    // painted surfaces use the AccountPalette gradient brushes.
    if (dark) {
        HeroPalette(
            pageBg = Color(0xFF1F1F1F),
            field = Color.White.copy(alpha = 0.07f),
            fieldBd = Color.White.copy(alpha = 0.20f),
            text = Color.White,
            muted = Color(0xFFB8B8B8),
            redText = Color.White,
            accent = Color(0xFFFFFFFF),
            ok = Color(0xFF30D158),
            cta = Color.White,
            onCta = Color(0xFF1A1A1A),
            dark = true,
        )
    } else {
        HeroPalette(
            pageBg = Color(0xFFF2F2F2),
            field = Color.White.copy(alpha = 0.62f),
            fieldBd = Color(0xFF1A1A1A).copy(alpha = 0.14f),
            text = Color(0xFF1A1A1A),
            muted = Color(0xFF555555),
            redText = Color(0xFF1A1A1A),
            accent = Color(0xFF262626),
            ok = Color(0xFF30D158),
            cta = Color(0xFF262626),
            onCta = Color(0xFFFFFFFF),
            dark = false,
        )
    }

private fun HeroPalette.accountPal(): AccountPalette =
    if (dark) AccountDarkPalette else AccountLightPalette

/** Gallery `.v-hero .poster`: gradient, 36/24/28 padding, centred.
 * (v2.1.22) The POSTER GRADIENT is re-skinned in dark mode to the
 * preview phone 8 `.lposter` ember gradient (radial amber
 * rgba(251,146,60,.38) at 70%/15% + radial #7c2d12 .55 at 20%/70%
 * over linear #1c0a00 -> #0a0a0f). Structure is untouched: 96px
 * logo, 26px name, 11px tagline, 14px line, same paddings. Light
 * mode keeps the gallery's red poster gradient. */
@Composable
private fun HeroPoster(pal: HeroPalette, bn: Boolean, compact: Boolean = false) {
    // (Design 18 Editorial Lines) Flat bg, centred design-28 "White Teal TV" mark with
    // faint halo ring + animated expanding ring, tagline, thin rule.
    // (owner: big app icon everywhere) Login/welcome/OTP and
    // signup all use the same big 104dp logo base (was 83dp,
    // signup compact 36dp); compact only tightens the paddings.
    val logoSize = 104.dp
    val faint = if (pal.dark) Color.White.copy(alpha = 0.15f) else Color.Black.copy(alpha = 0.13f)
    val transition = rememberInfiniteTransition(label = "halo")
    val pulse = transition.animateFloat(
        initialValue = 1f, targetValue = 1.24f,
        animationSpec = infiniteRepeatable(tween(2800, easing = LinearEasing), RepeatMode.Restart),
        label = "haloScale",
    )
    val pulseAlpha = transition.animateFloat(
        initialValue = 0.38f, targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(2800, easing = LinearEasing), RepeatMode.Restart),
        label = "haloAlpha",
    )
    Column(
        modifier = Modifier.fillMaxWidth()
            .padding(top = if (compact) 16.dp else 27.dp, start = 29.dp, end = 29.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier.size(logoSize * 1.26f)
                    .border(1.dp, faint, CircleShape),
            )
            Box(
                modifier = Modifier.size(logoSize * 1.26f)
                    .graphicsLayer {
                        scaleX = pulse.value; scaleY = pulse.value
                        alpha = pulseAlpha.value
                    }
                    .border(1.dp, pal.text, CircleShape),
            )
            AccountGradientLogo(pal.accountPal(), logoSize * 0.88f)
        }
        Spacer(Modifier.height(if (compact) 6.dp else 15.dp))
        Text(
            "WATCH ANYWHERE. ANYTIME.",
            color = pal.muted, fontSize = if (compact) 10.sp else 11.sp,
            fontWeight = FontWeight.Bold, letterSpacing = 3.5.sp, maxLines = 1,
        )
        Spacer(Modifier.height(if (compact) 11.dp else 22.dp))
        Box(
            modifier = Modifier.fillMaxWidth(0.44f).height(1.dp).background(faint),
        )
    }
}

/** (Design 18) Pill LOGIN / SIGN UP tabs, gradient selected. */
@Composable
private fun HeroTabs(pal: HeroPalette, bn: Boolean, mode: String, onMode: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (pal.dark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.07f),
                RoundedCornerShape(999.dp),
            )
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf("login" to ZaynI18n.t("LOGIN", "লগ ইন"), "signup" to ZaynI18n.t("SIGN UP", "সাইন আপ"))
            .forEach { (m, label) ->
                val tabGlyph = if (m == "login") ZaynGlyph.LOCK else ZaynGlyph.USERS
                val tabTile = if (m == "login") ZaynTiles.language else ZaynTiles.profiles
                val selected = mode == m
                Box(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(999.dp))
                        .background(
                            if (selected) pal.accountPal().gradientSelectedBrush()
                            else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)),
                            RoundedCornerShape(999.dp),
                        )
                        .clickable { onMode(m) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ZaynIconTile(tabGlyph, tabTile, size = 28.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            label,
                            color = if (selected) pal.onCta else pal.muted,
                            fontSize = 15.sp, fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp, maxLines = 1,
                        )
                    }
                }
            }
    }
}

/** (Design 18) DESIGN BY SAMIM credit, capital, muted, bottom. */
@Composable
private fun HeroCredit(pal: HeroPalette) {
    Text(
        "DESIGN BY SAMIM",
        color = pal.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold,
        letterSpacing = 4.sp, textAlign = TextAlign.Center, maxLines = 1,
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp),
    )
}

/** Gallery `.phone .pad`: 28px vertical, 24px sides. */
@Composable
private fun HeroPad(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, start = 32.dp, end = 32.dp, bottom = 20.dp),
    ) { content() }
}

/** Gallery `.ptitle`: 18px bold, margin-bottom 18px, centred. */
@Composable
private fun HeroTitle(text: String, pal: HeroPalette) {
    Text(
        text,
        style = pal.accountPal().gradientHeadingStyle(23.sp, FontWeight.Black),
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 15.dp, bottom = 6.dp),
    )
}

/** Preview phone 8 `.cta`: red #E8261C, 15px padding, 16px radius,
 * 16px weight 800, margin-top 16px. (The Hero Poster gallery said
 * 13px/12px/15px; the preview phone 8 governs the CTA.) */
@Composable
private fun HeroPrimaryButton(pal: HeroPalette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (enabled) pal.accountPal().gradientSelectedBrush()
                else pal.accountPal().gradientTrackBrush(),
                RoundedCornerShape(999.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 15.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) pal.onCta else pal.muted,
            fontSize = 16.sp, fontWeight = FontWeight.ExtraBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Gallery `.btn.ghost`: transparent, 1px field-border, card-text colour. */
@Composable
private fun HeroGhostButton(pal: HeroPalette, text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color.Transparent, RoundedCornerShape(999.dp))
            .border(1.dp, pal.fieldBd, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = pal.text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold) }
}

/** (v2.1.52) Login/signup field in the Settings-hub language:
 * label above, grouped radius-26 card-gradient field with the
 * colourful gradient icon tile for its kind (mail/phone/calendar/
 * user), exact ZaynTiles colours, B&W page background unchanged. */
@Composable
private fun HeroField(
    pal: HeroPalette,
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    icon: String = "user",
    // (v2.1.74) Cursor-carrying variant for the auto-formatted
    // DOB field; null keeps the plain String field everywhere else.
    valueState: TextFieldValue? = null,
    onValueStateChange: ((TextFieldValue) -> Unit)? = null,
) {
    Text(
        label.uppercase(),
        color = pal.muted, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
        letterSpacing = 1.7.sp,
        modifier = Modifier.fillMaxWidth().padding(top = 11.dp, bottom = 5.dp),
    )
    val (fieldGlyph, fieldTile) = when (icon) {
        "mail" -> ZaynGlyph.MAIL to ZaynTiles.language
        "phone" -> ZaynGlyph.PHONE to ZaynTiles.providers
        "calendar" -> ZaynGlyph.CALENDAR to ZaynTiles.media
        else -> ZaynGlyph.USERS to ZaynTiles.profiles
    }
    val fieldModifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(26.dp))
        .background(pal.accountPal().gradientCardBrush(), RoundedCornerShape(26.dp))
        .border(1.dp, pal.fieldBd, RoundedCornerShape(26.dp))
        .padding(horizontal = 16.dp, vertical = 12.dp)
    val decoration: @Composable (@Composable () -> Unit) -> Unit = { innerTextField ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            ZaynIconTile(fieldGlyph, fieldTile)
            Spacer(Modifier.width(12.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (value.isEmpty()) Text(placeholder, color = pal.muted, fontSize = 15.sp)
                innerTextField()
            }
        }
    }
    if (valueState != null && onValueStateChange != null) {
        BasicTextField(
            value = valueState,
            onValueChange = onValueStateChange,
            singleLine = true,
            textStyle = TextStyle(color = pal.text, fontSize = 15.sp),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            cursorBrush = SolidColor(pal.text),
            modifier = fieldModifier,
            decorationBox = decoration,
        )
    } else {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = pal.text, fontSize = 15.sp),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            cursorBrush = SolidColor(pal.text),
            modifier = fieldModifier,
            decorationBox = decoration,
        )
    }
}

/** Gallery `.hint`: 12px, 18px line-height, muted, centred. */
@Composable
private fun HeroHint(pal: HeroPalette, text: String, top: androidx.compose.ui.unit.Dp = 12.dp, bottom: androidx.compose.ui.unit.Dp = 0.dp) {
    Text(
        text,
        color = pal.muted, fontSize = 12.sp, lineHeight = 18.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = top, bottom = bottom),
    )
}

/** Gallery `.switch`: 13px muted, margin-top 16px, centred; action in red-text bold. */
@Composable
private fun HeroSwitch(pal: HeroPalette, prefix: String, action: String, onActionClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(prefix, color = pal.muted, fontSize = 14.sp)
        Text(
            action,
            color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clickable { onActionClick() }
                .padding(horizontal = 6.dp, vertical = 8.dp),
        )
    }
}

/** Error line (not in the gallery mock — kept functional, gallery red-text). */
@Composable
private fun HeroErrorText(pal: HeroPalette, text: String) {
    Text(
        text,
        color = pal.redText, fontSize = 14.sp, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, start = 24.dp, end = 24.dp),
    )
}

/** Status line (not in the gallery mock — kept functional, muted). */
@Composable
private fun HeroStatusText(pal: HeroPalette, text: String) {
    Text(
        text,
        color = pal.muted, fontSize = 14.sp, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, start = 24.dp, end = 24.dp),
    )
}

/** Gallery `.sex`: two options, 11px padding, 10px radius, 14px bold; selected = red bg + white text. */
@Composable
private fun HeroSexRow(pal: HeroPalette, bn: Boolean, sex: String, onSexChange: (String) -> Unit) {
    Text(
        ZaynI18n.t("Gender", "লিঙ্গ"),
        color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HeroSexOption(pal, ZaynI18n.t("Male", "পুরুষ"), selected = sex == "male") { onSexChange("male") }
        HeroSexOption(pal, ZaynI18n.t("Female", "মহিলা"), selected = sex == "female") { onSexChange("female") }
    }
}

@Composable
private fun RowScope.HeroSexOption(pal: HeroPalette, label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) pal.accountPal().gradientSelectedBrush()
                else pal.accountPal().gradientChipBrush(),
                RoundedCornerShape(999.dp),
            )
            .border(1.dp, if (selected) Color.Transparent else pal.fieldBd, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ZaynIconTile(ZaynGlyph.USERS, ZaynTiles.profiles, size = 28.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                label,
                color = if (selected) pal.onCta else pal.text,
                fontSize = 15.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun Modifier.dashedCircleBorder(color: Color, strokeWidth: androidx.compose.ui.unit.Dp = 2.dp): Modifier =
    this.drawBehind {
        val w = strokeWidth.toPx()
        drawCircle(
            color = color,
            radius = (size.minDimension - w) / 2f,
            style = Stroke(width = w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)),
        )
    }

/** (v2.1.52) Signup photo row: the chosen photo itself fills the
 * circle centred (ProfileAvatar single-ring exact layout); empty
 * state is the profiles-gradient circle with a white users glyph. */
@Composable
private fun HeroPhotoTile(pal: HeroPalette, bn: Boolean, photo: String, onAdd: () -> Unit, onRemove: () -> Unit) {
    val hasPhoto = photo.isNotBlank()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(pal.accountPal().gradientCardBrush(), RoundedCornerShape(26.dp))
            .border(1.dp, pal.fieldBd, RoundedCornerShape(26.dp))
            .clickable(onClick = onAdd)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasPhoto) {
            ProfileAvatar(pal.accountPal(), "Z", "", photo, 56.dp)
        } else {
            Box(
                modifier = Modifier.size(56.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(ZaynTiles.profiles.first, ZaynTiles.profiles.second),
                            start = Offset.Zero, end = Offset.Infinite,
                        ),
                        CircleShape,
                    )
                    .dashedCircleBorder(Color.White.copy(alpha = 0.38f)),
                contentAlignment = Alignment.Center,
            ) {
                ZaynGlyphIcon(ZaynGlyph.USERS, Color.White, size = 28.dp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (hasPhoto) ZaynI18n.t("Photo added", "ছবি যোগ হয়েছে") else ZaynI18n.t("Add photo", "ছবি যোগ করুন"),
                    color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, lineHeight = 20.sp,
                )
                if (!hasPhoto) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        ZaynI18n.t("Optional", "ঐচ্ছিক"),
                        color = pal.ok, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(pal.accountPal().gradientChipBrush(), RoundedCornerShape(20.dp))
                            .border(1.dp, pal.fieldBd, RoundedCornerShape(20.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            if (hasPhoto) {
                Text(
                    ZaynI18n.t("Remove", "সরান"),
                    color = pal.redText, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { onRemove() }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                )
            } else {
                Text(ZaynI18n.t("Add a photo or leave it empty", "ছবি যোগ করুন বা খালি রাখুন"), color = pal.muted, fontSize = 12.sp)
            }
        }
    }
}

/**
 * Gallery `.otp`: 6 boxes, 8px gap, 12px padding, 22px bold, 10px radius.
 * One BasicTextField drives the boxes (same otp.code state as before —
 * setOtpCode still filters digits and takes 6); the inner text is
 * invisible (alpha 0) and only the boxes render.
 */
@Composable
private fun HeroOtpBoxes(pal: HeroPalette, code: String, onCodeChange: (String) -> Unit) {
    BasicTextField(
        value = code,
        onValueChange = onCodeChange,
        singleLine = true,
        textStyle = TextStyle(color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.Bold),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        cursorBrush = SolidColor(Color.Transparent),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        decorationBox = { innerTextField ->
            Box {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(pal.accountPal().gradientCardBrush(), RoundedCornerShape(26.dp))
                        .border(1.dp, pal.fieldBd, RoundedCornerShape(26.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ZaynIconTile(ZaynGlyph.LOCK, ZaynTiles.language)
                    for (i in 0 until 6) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(pal.field, RoundedCornerShape(14.dp))
                                .border(1.dp, pal.fieldBd, RoundedCornerShape(14.dp))
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                code.getOrNull(i)?.toString() ?: "",
                                color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                Box(modifier = Modifier.alpha(0f)) { innerTextField() }
            }
        },
    )
}

/**
 * (Phase 3) Login + Mobile OTP screens; (Phase 5A) the ONLY boot-time
 * authentication interface — the legacy WebView auth overlay was
 * removed and MainActivity shows this Login (Welcome mode) at boot for
 * a signed-out user. Welcome / Login / Signup / OTP, OTP-only sign-in.
 * No Guest anywhere; Google login REMOVED 2026-11-29.
 * The OTP code lives only in the OTP text-field state (audit §3.5).
 * (Phase 5B) Restyled to gallery design #1 Hero Poster (see header).
 * onBack is kept for signature stability — the gallery has no on-screen
 * Back button; system Back still double-backs to exit in boot-login mode.
 */
@Composable
fun LoginScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val state = vm.uiState.value.login
    // (v2.1.24) Auth screens follow the selected language (Bengali
    // only — the other 9 languages fall back to English, as in Fix 19).
    val bn = vm.uiState.value.isBengali
    val dark = isSystemInDarkTheme()
    val hero = heroPalette(dark)
    val scroll = rememberScrollState()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(hero.accountPal().gradientBgBrush()) // (v2.6.8 grey) page gradient
            .statusBarsPadding()
            .navigationBarsPadding(),
        // (Phase 5B, owner rule) The WHOLE Welcome content sits CENTRED
        // vertically. The Box centres the scrollable column when it is
        // shorter than the screen; when it is taller it fills the screen
        // and scrolls from the top. Login/Signup stay top-aligned.
        contentAlignment = if (state.mode == "welcome") Alignment.Center else Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(scroll),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HeroPoster(hero, bn, compact = state.mode == "signup")
            when (state.mode) {
                "signup" -> SignupForm(hero, vm)
                "login" -> LoginForm(hero, vm)
                else -> {
                    HeroPad {
                        HeroTitle(ZaynI18n.t("Welcome to Zayn Play", "Zayn Play-এ স্বাগতম"), hero)
                        HeroPrimaryButton(hero, ZaynI18n.t("Log in", "লগ ইন")) {
                            vm.setLoginField(state.copy(mode = "login", error = null))
                        }
                        HeroGhostButton(hero, ZaynI18n.t("Sign up", "সাইন আপ")) {
                            vm.setLoginField(state.copy(mode = "signup", error = null))
                        }
                        HeroHint(hero, ZaynI18n.t("Log in takes you to the login screen.\nSign up creates a new account.", "লগ ইন করলে লগইন পেজে যাবেন।\nসাইন আপ করলে নতুন অ্যাকাউন্ট তৈরি হবে।"))
                    }
                }
            }
            if (!state.error.isNullOrBlank()) HeroErrorText(hero, state.error)
            if (state.busy) HeroStatusText(hero, ZaynI18n.t("Sending code…", "কোড পাঠানো হচ্ছে…"))
            val loginContext = LocalContext.current
            val loginVersion = remember(loginContext) { liveVersionName(loginContext) }
            Text(
                "Zayn Play • v$loginVersion",
                color = hero.muted, fontSize = 12.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp),
            )
            HeroCredit(hero)
        }
    }
}

@Composable
private fun LoginForm(pal: HeroPalette, vm: AccountViewModel) {
    val state = vm.uiState.value.login
    val bn = vm.uiState.value.isBengali
    val sending = state.busy || vm.uiState.value.otp.sending
    HeroPad {
        HeroTabs(pal, bn, "login") { vm.setLoginField(state.copy(mode = it, error = null)) }
        HeroTitle(ZaynI18n.t("Welcome back", "আবার স্বাগতম"), pal)
        HeroHint(pal, ZaynI18n.t("We will send a one-time code to your email.", "আপনার ইমেলে একবারের কোড পাঠাব"), top = 0.dp, bottom = 6.dp)
        HeroField(
            pal = pal,
            label = ZaynI18n.t("Email address", "ইমেল"),
            value = state.email,
            onValueChange = { vm.setLoginField(state.copy(email = it)) },
            placeholder = "you@example.com",
            keyboardType = KeyboardType.Email,
            icon = "mail",
        )
        HeroGhostButton(
            pal,
            if (sending) {
                ZaynI18n.t("Sending code…", "কোড পাঠানো হচ্ছে…")
            } else {
                ZaynI18n.t("SEND CODE", "কোড পাঠান")
            },
        ) {
            if (sending) return@HeroGhostButton
            if (!AccountStrings.validEmail(state.email.trim())) {
                vm.setLoginField(state.copy(error = AccountStrings.authReqError(0, "invalid_email", "", bn)))
                return@HeroGhostButton
            }
            vm.setLoginField(state.copy(email = state.email.trim(), error = null))
            vm.requestOtp(state.email.trim(), "login", isSignup = false)
        }
        HeroSwitch(pal, ZaynI18n.t("New to Zayn Play? ", "Zayn Play-তে নতুন? "), ZaynI18n.t("Create account", "অ্যাকাউন্ট তৈরি করুন")) {
            vm.setLoginField(state.copy(mode = "signup", error = null))
        }
    }
}

@Composable
private fun SignupForm(pal: HeroPalette, vm: AccountViewModel) {
    val state = vm.uiState.value.login
    val bn = vm.uiState.value.isBengali
    val sending = state.busy || vm.uiState.value.otp.sending
    HeroPad {
        HeroTabs(pal, bn, "signup") { vm.setLoginField(state.copy(mode = it, error = null)) }
        HeroTitle(ZaynI18n.t("Create account", "অ্যাকাউন্ট তৈরি করুন"), pal)
        HeroHint(pal, ZaynI18n.t("Tap the circle to add your profile photo", "গোলটিতে ট্যাপ করে প্রোফাইল ছবি যোগ করুন"), top = 0.dp, bottom = 2.dp)
        HeroPhotoTile(
            pal = pal,
            bn = bn,
            photo = state.photo,
            onAdd = { vm.requestSignupPhoto() },
            onRemove = { vm.clearSignupPhoto() },
        )
        HeroField(
            pal, ZaynI18n.t("Full name", "নাম"), state.name,
            { vm.setLoginField(state.copy(name = it)) },
            ZaynI18n.t("Your name", "আপনার নাম"),
        )
        HeroField(
            pal = pal,
            label = ZaynI18n.t("Email ID", "ইমেল"),
            value = state.email,
            onValueChange = { vm.setLoginField(state.copy(email = it)) },
            placeholder = "you@example.com",
            keyboardType = KeyboardType.Email,
            icon = "mail",
        )
        HeroHint(pal, ZaynI18n.t("OTP will verify this email", "OTP দিয়ে এই ইমেল যাচাই করা হবে"), top = 6.dp)
        HeroField(
            pal = pal,
            label = ZaynI18n.t("Mobile number", "মোবাইল নম্বর"),
            value = state.mobile,
            onValueChange = { vm.setLoginField(state.copy(mobile = it)) },
            placeholder = "+91 98765 43210",
            keyboardType = KeyboardType.Phone,
            icon = "phone",
        )
        HeroSexRow(pal, bn, state.sex) { vm.setLoginField(state.copy(sex = it)) }
        // (v2.1.74 DOB cursor fix) TextFieldValue with digit-count
        // cursor mapping: the String field kept the cursor at the
        // same numeric offset when a "/" was auto-inserted, so it
        // landed before the digit just typed and later digits
        // scrambled the year. See formatDobInputWithCursor.
        var dobField by remember {
            mutableStateOf(TextFieldValue(state.dob, TextRange(state.dob.length)))
        }
        LaunchedEffect(state.dob) {
            if (state.dob != dobField.text) {
                dobField = TextFieldValue(state.dob, TextRange(state.dob.length))
            }
        }
        HeroField(
            pal = pal,
            label = ZaynI18n.t("Date of birth", "জন্ম তারিখ"),
            value = state.dob,
            onValueChange = {},
            placeholder = "DD / MM / YYYY",
            keyboardType = KeyboardType.Number,
            icon = "calendar",
            valueState = dobField,
            onValueStateChange = { next ->
                val (formatted, cursor) = AccountStrings.formatDobInputWithCursor(
                    next.text, next.selection.start,
                )
                dobField = TextFieldValue(formatted, TextRange(cursor))
                vm.setLoginField(state.copy(dob = formatted))
            },
        )
        HeroGhostButton(
            pal,
            if (sending) {
                ZaynI18n.t("Sending code…", "কোড পাঠানো হচ্ছে…")
            } else {
                ZaynI18n.t("SEND CODE", "কোড পাঠান")
            },
        ) {
            if (sending) return@HeroGhostButton
            if (state.name.trim().isBlank() || state.name.length > 100) {
                vm.setLoginField(state.copy(error = AccountStrings.authReqError(0, "invalid_name", "", bn)))
                return@HeroGhostButton
            }
            if (!AccountStrings.validMobile(state.mobile.trim())) {
                vm.setLoginField(state.copy(error = AccountStrings.authReqError(0, "invalid_mobile_number", "", bn)))
                return@HeroGhostButton
            }
            if (AccountStrings.dobToIso(state.dob).isBlank()) {
                vm.setLoginField(state.copy(error = AccountStrings.authReqError(0, "invalid_birth_date", "", bn)))
                return@HeroGhostButton
            }
            if (!AccountStrings.validEmail(state.email.trim())) {
                vm.setLoginField(state.copy(error = AccountStrings.authReqError(0, "invalid_email", "", bn)))
                return@HeroGhostButton
            }
            vm.setLoginField(
                state.copy(
                    name = state.name.trim(), email = state.email.trim(),
                    mobile = state.mobile.trim(), dob = state.dob.trim(), error = null,
                ),
            )
            vm.requestOtp(state.email.trim(), "signup", isSignup = true)
        }
        HeroHint(pal, ZaynI18n.t("Terms & Privacy Policy apply.", "শর্ত ও গোপনীয়তা নীতি প্রযোজ্য।"), top = 12.dp)
        HeroSwitch(pal, ZaynI18n.t("Already have an account? ", "অ্যাকাউন্ট আছে? "), ZaynI18n.t("Login", "লগ ইন")) {
            vm.setLoginField(state.copy(mode = "login", error = null))
        }
    }
}

@Composable
fun OtpScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val otp = vm.uiState.value.otp
    val bn = vm.uiState.value.isBengali
    val dark = isSystemInDarkTheme()
    val hero = heroPalette(dark)
    val scroll = rememberScrollState()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(hero.accountPal().gradientBgBrush()) // (v2.6.8 grey) page gradient
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(scroll),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HeroPoster(hero, bn)
            HeroPad {
                HeroTitle(ZaynI18n.t("Enter verification code", "যাচাইকরণ কোড লিখুন"), hero)
                Text(
                    ZaynI18n.t("Code sent to", "কোড পাঠানো হয়েছে"),
                    color = hero.muted, fontSize = 12.sp, lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    otp.email,
                    color = hero.text, fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                )
                HeroHint(
                    hero,
                    ZaynI18n.t("Expires in 10 minutes", "১০ মিনিটের মধ্যে মেয়াদ শেষ হবে"),
                    top = 2.dp, bottom = 4.dp,
                )
                HeroOtpBoxes(hero, otp.code) { vm.setOtpCode(it) }
                if (otp.sending) HeroStatusText(hero, ZaynI18n.t("Sending code…", "কোড পাঠানো হচ্ছে…"))
                if (otp.sent) HeroStatusText(hero, ZaynI18n.t("Code sent — check your email (also check spam).", "কোড পাঠানো হয়েছে — ইমেল দেখুন (স্প্যামও দেখুন)।"))
                if (!otp.error.isNullOrBlank()) HeroErrorText(hero, otp.error)
                // Verify is disabled on failed (audit §3.1) — the user must request again.
                HeroPrimaryButton(
                    hero, if (otp.verifying) ZaynI18n.t("Verifying…", "যাচাই করা হচ্ছে…") else ZaynI18n.t("VERIFY & LOGIN", "যাচাই করে লগ ইন"),
                    enabled = !otp.failed && !otp.verifying && !otp.sending && otp.code.length == 6,
                ) { vm.verifyOtp() }
                val resendBlocked = otp.sending || otp.verifying || otp.resendCooldownSec > 0
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        ZaynI18n.t("Did not get the code? ", "কোড পাননি? "),
                        color = hero.muted, fontSize = 13.sp,
                    )
                    Text(
                        when {
                            otp.resendCooldownSec > 0 && bn -> "আবার কোড পাঠান (${otp.resendCooldownSec}s)"
                            otp.resendCooldownSec > 0 -> "Resend code (${otp.resendCooldownSec}s)"
                            bn -> "আবার কোড পাঠান"
                            else -> "Resend code"
                        },
                        color = if (resendBlocked) hero.muted else hero.accent,
                        fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(enabled = !resendBlocked) { vm.resendOtp() }
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                    )
                }
                val otpContext = LocalContext.current
                val otpVersion = remember(otpContext) { liveVersionName(otpContext) }
                Text(
                    "Zayn Play • v$otpVersion",
                    color = hero.muted, fontSize = 12.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp),
                )
                HeroCredit(hero)
            }
        }
    }
}
