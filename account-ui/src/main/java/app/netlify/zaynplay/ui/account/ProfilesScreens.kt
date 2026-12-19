package app.netlify.zaynplay.ui.account

import app.netlify.zaynplay.accountui.R

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (v2.1.36) Sub-profile screens, as previewed and confirmed by the
 * owner: Who's watching, Settings > Profiles management, add/edit
 * (name, default avatar set or own photo, PIN lock, default), and
 * the PIN pad. Black-and-white Dark/Light throughout.
 */

/** Built-in avatar designs (ids stored on the profile). */
val PROFILE_AVATARS = (0 until 12).map { "avatar:$it" }

@Composable
fun ProfileAvatar(
    pal: AccountPalette,
    name: String,
    avatar: String,
    photo: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, photo) {
        value = withContext(Dispatchers.Default) {
            try {
                if (photo.isBlank()) {
                    null
                } else {
                    val base64 = if (photo.contains(",")) {
                        photo.substringAfter(",")
                    } else {
                        photo
                    }
                    if (base64.isBlank()) {
                        null
                    } else {
                        val bytes = android.util.Base64.decode(
                            base64, android.util.Base64.DEFAULT,
                        )
{ b: ByteArray ->
                            // (ultimate opt) Sampled decode: a synced/backup
                            // photo can be full-size; avatar shows <=92dp.
                            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, bounds)
                            var sample = 1
                            while (bounds.outWidth / (sample * 2) >= 512 && bounds.outHeight / (sample * 2) >= 512) sample *= 2
                            android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                        }(bytes)
                    }
                }
            } catch (e: Exception) {
                null
            }
        }
    }
    val bmp = bitmap
    // (v2.1.52) Exact avatar layout: ONE conic ring (3dp), then the
    // content fills the whole inner circle. A photo is fillMaxSize +
    // Crop + centred + clipped to the circle — no offset, no empty
    // corners, no second ring/border, no inner card showing around
    // it. (A ring baked into the photo data itself cannot be
    // removed by layout.)
    Box(
        modifier = modifier.size(size).clip(CircleShape)
            .background(if (androidx.compose.foundation.isSystemInDarkTheme()) Color(0xFFE2E2E2) else Color(0xFF555555), CircleShape)
            .padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            bmp != null -> Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.Center,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
            avatar.startsWith("avatar:") -> {
                val index = avatar.removePrefix("avatar:").toIntOrNull() ?: 0
                Box(
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    AvatarDesign(pal, index, Modifier.fillMaxSize())
                }
            }
            else -> Box(
                modifier = Modifier.fillMaxSize().clip(CircleShape)
                    .background(pal.gradientCardBrush(), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    name.trim().firstOrNull()?.uppercase() ?: "Z",
                    style = pal.gradientHeadingStyle(
                        (size.value * 0.42f).sp, FontWeight.ExtraBold,
                    ),
                )
            }
        }
    }
}

/** One of the 12 bundled black-and-white avatar designs. */
@Composable
private fun AvatarDesign(pal: AccountPalette, index: Int, modifier: Modifier) {
    val dark = isSystemInDarkTheme()
    val fg = if (dark) Color.White else Color.Black
    val bg = if (dark) Color(0xFF333333) else Color(0xFFFFFFFF)
    Canvas(modifier = modifier.background(pal.gradientChipBrush())) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        when (index % 12) {
            0 -> { // play triangle
                val path = Path().apply {
                    moveTo(cx - w * 0.14f, cy - h * 0.20f)
                    lineTo(cx - w * 0.14f, cy + h * 0.20f)
                    lineTo(cx + w * 0.22f, cy)
                    close()
                }
                drawPath(path, fg)
            }
            1 -> { // rings
                drawCircle(fg, w * 0.30f, Offset(cx, cy), style = Stroke(w * 0.05f))
                drawCircle(fg, w * 0.17f, Offset(cx, cy), style = Stroke(w * 0.05f))
                drawCircle(fg, w * 0.05f, Offset(cx, cy))
            }
            2 -> { // star
                val path = Path()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) w * 0.32f else w * 0.14f
                    val a = -Math.PI / 2 + i * Math.PI / 5
                    val x = cx + (r * Math.cos(a)).toFloat()
                    val y = cy + (r * Math.sin(a)).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                drawPath(path, fg)
            }
            3 -> { // moon
                drawCircle(fg, w * 0.28f, Offset(cx, cy))
                drawCircle(bg, w * 0.24f, Offset(cx + w * 0.13f, cy - h * 0.08f))
            }
            4 -> { // bolt
                val path = Path().apply {
                    moveTo(cx + w * 0.08f, cy - h * 0.34f)
                    lineTo(cx - w * 0.18f, cy + h * 0.04f)
                    lineTo(cx - w * 0.01f, cy + h * 0.04f)
                    lineTo(cx - w * 0.08f, cy + h * 0.34f)
                    lineTo(cx + w * 0.18f, cy - h * 0.04f)
                    lineTo(cx + w * 0.01f, cy - h * 0.04f)
                    close()
                }
                drawPath(path, fg)
            }
            5 -> { // heart
                val path = Path().apply {
                    moveTo(cx, cy + h * 0.26f)
                    cubicTo(
                        cx - w * 0.42f, cy - h * 0.02f,
                        cx - w * 0.26f, cy - h * 0.34f,
                        cx, cy - h * 0.14f,
                    )
                    cubicTo(
                        cx + w * 0.26f, cy - h * 0.34f,
                        cx + w * 0.42f, cy - h * 0.02f,
                        cx, cy + h * 0.26f,
                    )
                    close()
                }
                drawPath(path, fg)
            }
            6 -> { // stripes
                for (i in -2..2) {
                    drawLine(
                        fg,
                        Offset(cx + i * w * 0.16f - w * 0.2f, h),
                        Offset(cx + i * w * 0.16f + w * 0.2f, 0f),
                        strokeWidth = w * 0.07f,
                    )
                }
            }
            7 -> { // dots grid
                for (r in -1..1) {
                    for (c in -1..1) {
                        drawCircle(
                            fg, w * 0.055f,
                            Offset(cx + c * w * 0.22f, cy + r * h * 0.22f),
                        )
                    }
                }
            }
            8 -> { // crown
                val path = Path().apply {
                    moveTo(cx - w * 0.30f, cy + h * 0.18f)
                    lineTo(cx - w * 0.30f, cy - h * 0.10f)
                    lineTo(cx - w * 0.13f, cy + h * 0.02f)
                    lineTo(cx, cy - h * 0.24f)
                    lineTo(cx + w * 0.13f, cy + h * 0.02f)
                    lineTo(cx + w * 0.30f, cy - h * 0.10f)
                    lineTo(cx + w * 0.30f, cy + h * 0.18f)
                    close()
                }
                drawPath(path, fg)
            }
            9 -> { // wave
                val path = Path().apply {
                    moveTo(w * 0.14f, cy)
                    cubicTo(
                        w * 0.32f, cy - h * 0.30f,
                        w * 0.44f, cy + h * 0.30f,
                        w * 0.58f, cy,
                    )
                    cubicTo(
                        w * 0.70f, cy - h * 0.24f,
                        w * 0.80f, cy + h * 0.18f,
                        w * 0.88f, cy,
                    )
                }
                drawPath(path, fg, style = Stroke(w * 0.07f))
            }
            10 -> { // diamond
                val path = Path().apply {
                    moveTo(cx, cy - h * 0.32f)
                    lineTo(cx + w * 0.26f, cy)
                    lineTo(cx, cy + h * 0.32f)
                    lineTo(cx - w * 0.26f, cy)
                    close()
                }
                drawPath(path, fg)
            }
            else -> { // smile
                drawCircle(fg, w * 0.32f, Offset(cx, cy), style = Stroke(w * 0.05f))
                drawCircle(fg, w * 0.045f, Offset(cx - w * 0.12f, cy - h * 0.08f))
                drawCircle(fg, w * 0.045f, Offset(cx + w * 0.12f, cy - h * 0.08f))
                drawArc(
                    fg, 25f, 130f, false,
                    topLeft = Offset(cx - w * 0.17f, cy - h * 0.10f),
                    size = androidx.compose.ui.geometry.Size(w * 0.34f, h * 0.34f),
                    style = Stroke(w * 0.05f),
                )
            }
        }
    }
}

@Composable
private fun LockBadge(pal: AccountPalette) {
    Box(
        modifier = Modifier.size(26.dp).clip(CircleShape)
            .background(
                androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(ZaynTiles.profiles.first, ZaynTiles.profiles.second),
                ),
                CircleShape,
            )
            .border(1.dp, Color.White.copy(alpha = 0.38f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(14.dp)) {
            val fg = Color.White
            val w = size.width
            val h = size.height
            drawArc(
                fg, 180f, 180f, false,
                topLeft = Offset(w * 0.24f, h * 0.08f),
                size = androidx.compose.ui.geometry.Size(w * 0.52f, h * 0.52f),
                style = Stroke(w * 0.13f),
            )
            drawRoundRect(
                fg,
                topLeft = Offset(w * 0.16f, h * 0.42f),
                size = androidx.compose.ui.geometry.Size(w * 0.68f, h * 0.50f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.10f),
            )
        }
    }
}

@Composable
private fun BadgePill(pal: AccountPalette, text: String) {
    Text(
        text,
        color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(99.dp))
            .background(
                androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(ZaynTiles.profiles.first, ZaynTiles.profiles.second),
                ),
                RoundedCornerShape(99.dp),
            )
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

// ---- Who's watching ----

/**
 * (2026-12-16 owner redesign) Who's watching style screen — used at
 * boot (ask-on-open) AND as the Settings > Profiles entry: back
 * arrow top-left (Settings entry only), ZAYN PLAY logo, big circular
 * profiles with names, lock badge, Default/Active marks, tap to
 * switch (PIN pad when locked), Manage Profiles pill below opening
 * the manage page (edit / make default / delete / add / PIN /
 * ask-on-open). Own black-and-white design, Dark/Light.
 * (2026-12-16 owner tweak) BOTH Who's watching screens (app-open
 * and Settings > Profiles) show ONLY existing profiles to choose
 * (+ Manage Profiles) — no plus/Add circle; creating a profile
 * happens only inside Manage Profiles.
 */
@Composable
fun WhoIsWatchingScreen(
    pal: AccountPalette,
    vm: AccountViewModel,
    onBack: () -> Unit,
    fromSettings: Boolean = false,
) {
    val state by vm.uiState.collectAsState()
    val bn = state.isBengali
    val profiles = state.profiles.profiles
    LaunchedEffect(Unit) { vm.loadProfiles() }
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .accountContentWidth(vm.formFactor)
                .statusBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            // Icon preview design 28 "White Teal TV" (owner pick 2026-12-17).
            AccountGradientLogo(pal, 120.dp)
            Spacer(Modifier.height(20.dp))
            Text(
                if (bn) "কে দেখছেন?" else "Who's watching?",
                style = pal.gradientHeadingStyle(32.sp, FontWeight.ExtraBold),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(36.dp))
            // Existing profiles only, both entries (no Add circle);
            // Add lives inside Manage Profiles (owner 2026-12-16).
            val cells: List<SubProfile> = profiles
            cells.chunked(2).forEach { rowCells ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    rowCells.forEach { profile ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.width(140.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .clickable {
                                    if (profile.isActive) {
                                        vm.goHome()
                                    } else if (profile.hasPin) {
                                        vm.navigateTo(
                                            AccountDestination.ProfilePin(profile.id, "switch"),
                                        )
                                    } else {
                                        vm.switchSubProfile(profile.id, "") { vm.goHome() }
                                    }
                                }
                                .padding(vertical = 8.dp),
                        ) {
                            Box {
                                ProfileAvatar(
                                    pal, profile.name, profile.avatar,
                                    profile.photo, 116.dp,
                                )
                                if (profile.hasPin) {
                                    Box(
                                        modifier = Modifier.align(Alignment.BottomEnd)
                                            .offset(x = 2.dp, y = 2.dp),
                                    ) { LockBadge(pal) }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                profile.name,
                                style = pal.gradientHeadingStyle(16.sp, FontWeight.Bold),
                                textAlign = TextAlign.Center,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                                    .padding(horizontal = 4.dp),
                            )
                            val marks = mutableListOf<String>()
                            if (profile.isActive) {
                                marks += if (bn) "এখন ব্যবহার হচ্ছে" else "Active"
                            }
                            if (profile.isDefault) {
                                marks += if (bn) "ডিফল্ট" else "Default"
                            }
                            if (marks.isNotEmpty()) {
                                Spacer(Modifier.height(5.dp))
                                BadgePill(pal, marks.joinToString(" • "))
                            }
                        }
                    }
                    repeat(2 - rowCells.size) { Spacer(Modifier.width(140.dp)) }
                }
                Spacer(Modifier.height(20.dp))
            }
            Spacer(Modifier.height(16.dp))
            // Manage Profiles pill (outlined, centred, own B&W design)
            Box(
                modifier = Modifier.clip(RoundedCornerShape(99.dp))
                    .background(pal.gradientChipBrush(), RoundedCornerShape(99.dp))
                    .border(1.dp, pal.border, RoundedCornerShape(99.dp))
                    .clickable {
                        vm.navigateTo(AccountDestination.ManageProfiles)
                    }
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ZaynIconTile(ZaynGlyph.USERS, ZaynTiles.profiles, size = 28.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (bn) "প্রোফাইল পরিচালনা করুন" else "Manage Profiles",
                        color = pal.muted, fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (fromSettings) {
            Box(
                modifier = Modifier.align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 16.dp, top = 12.dp)
                    .size(52.dp).clip(CircleShape)
                    .background(pal.gradientChipBrush(), CircleShape)
                    .border(1.dp, pal.border, CircleShape)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(26.dp)) {
                    val fg = pal.text
                    val w = size.width
                    val h = size.height
                    drawLine(
                        fg, Offset(w * 0.82f, h * 0.5f),
                        Offset(w * 0.22f, h * 0.5f), strokeWidth = w * 0.11f,
                    )
                    drawLine(
                        fg, Offset(w * 0.22f, h * 0.5f),
                        Offset(w * 0.48f, h * 0.24f), strokeWidth = w * 0.11f,
                    )
                    drawLine(
                        fg, Offset(w * 0.22f, h * 0.5f),
                        Offset(w * 0.48f, h * 0.76f), strokeWidth = w * 0.11f,
                    )
                }
            }
        }
    }
}

// ---- Settings > Profiles ----

@Composable
fun ProfilesScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val state by vm.uiState.collectAsState()
    val bn = state.isBengali
    val profiles = state.profiles.profiles
    var deleteTarget by remember { mutableStateOf<SubProfile?>(null) }
    LaunchedEffect(Unit) { vm.loadProfiles() }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .accountContentWidth(vm.formFactor)
            .padding(bottom = 112.dp),
    ) {
        AccountHeader(pal, if (bn) "প্রোফাইল পরিচালনা করুন" else "Manage Profiles", onBack = onBack, subtitle = if (bn) "প্রোফাইল আপনার অ্যাকাউন্টে সিঙ্ক হয়" else "Profiles sync to your account")
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            Text(
                if (bn) {
                    "প্রতিটি প্রোফাইলের নিজের লাইব্রেরি, Continue Watching ও প্রোভাইডার থাকবে। সব আপনার অ্যাকাউন্টে সিঙ্ক হয়।"
                } else {
                    "Each profile has its own library, Continue Watching and providers. Everything syncs to your account."
                },
                color = pal.muted, fontSize = 13.sp, lineHeight = 18.sp,
            )
            Spacer(Modifier.height(14.dp))
            // (v2.1.52) One grouped radius-26 list, flat profile
            // rows with hairlines — same as the Settings hub.
            SmokySettingsCard(pal, sideMargin = 0.dp) {
              Column {
                profiles.forEachIndexed { profileIndex, profile ->
                if (profileIndex > 0) AccountDivider(pal, inset = 80.dp)
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            ProfileAvatar(
                                pal, profile.name, profile.avatar, profile.photo, 52.dp,
                            )
                            if (profile.hasPin) {
                                Box(
                                    modifier = Modifier.align(Alignment.BottomEnd)
                                        .offset(x = 2.dp, y = 2.dp),
                                ) { LockBadge(pal) }
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                profile.name, color = pal.text, fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            val tags = mutableListOf<String>()
                            if (profile.isActive) {
                                tags += if (bn) "এখন ব্যবহার হচ্ছে" else "Active now"
                            }
                            if (profile.isDefault) {
                                tags += if (bn) "ডিফল্ট" else "Default"
                            }
                            if (profile.hasPin) {
                                tags += if (bn) "PIN লক" else "PIN locked"
                            }
                            if (tags.isNotEmpty()) {
                                Text(
                                    tags.joinToString(" • "),
                                    color = pal.muted, fontSize = 12.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(start = 56.dp),
                    ) {
                        if (!profile.isActive) {
                            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                if (profile.hasPin) {
                                    vm.navigateTo(
                                        AccountDestination.ProfilePin(profile.id, "switch"),
                                    )
                                } else {
                                    vm.switchSubProfile(profile.id, "") { vm.goHome() }
                                }
                            }) {
                                Text(
                                    if (bn) "বদলান" else "Switch",
                                    color = pal.accentText, fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                            if (profile.hasPin) {
                                vm.navigateTo(
                                    AccountDestination.ProfilePin(profile.id, "edit"),
                                )
                            } else {
                                vm.navigateTo(AccountDestination.ProfileEdit(profile.id))
                            }
                        }) {
                            Text(if (bn) "সম্পাদনা" else "Edit", color = pal.text)
                        }
                        if (!profile.isDefault) {
                            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                if (profile.hasPin) {
                                    vm.navigateTo(
                                        AccountDestination.ProfilePin(profile.id, "default"),
                                    )
                                } else {
                                    vm.setDefaultSubProfile(profile.id)
                                }
                            }) {
                                Text(
                                    if (bn) "ডিফল্ট করুন" else "Make default",
                                    color = pal.text,
                                )
                            }
                        }
                        if (profile.hasPin) {
                            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                vm.navigateTo(
                                    AccountDestination.ProfilePin(profile.id, "removepin"),
                                )
                            }) {
                                Text(
                                    if (bn) "PIN সরান" else "Remove PIN",
                                    color = pal.text,
                                )
                            }
                        }
                        if (profiles.size > 1) {
                            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                if (profile.hasPin) {
                                    vm.navigateTo(
                                        AccountDestination.ProfilePin(profile.id, "delete"),
                                    )
                                } else {
                                    deleteTarget = profile
                                }
                            }) {
                                Text(if (bn) "মুছুন" else "Delete", color = pal.danger)
                            }
                        }
                    }
                }
                }
              }
            }
            Spacer(Modifier.height(14.dp))
            AccountPrimaryButton(
                pal,
                if (bn) "নতুন প্রোফাইল যোগ করুন" else "Add profile",
            ) {
                vm.navigateTo(AccountDestination.ProfileEdit(""))
            }
            Spacer(Modifier.height(16.dp))
            SmokySettingsCard(pal, sideMargin = 0.dp) {
                AccountToggleRow(
                    pal,
                    if (bn) "অ্যাপ খুললে প্রোফাইল জিজ্ঞেস করুন" else "Ask profile on app open",
                    if (bn) {
                        "বন্ধ থাকলে ডিফল্ট প্রোফাইল নিজে থেকে খুলবে"
                    } else {
                        "Off: the default profile opens automatically"
                    },
                    state.profiles.askOnOpen,
                ) { vm.setAskOnOpen(it) }
            }
        }
    }
    val target = deleteTarget
    if (target != null) {
        AccountGradientDialog(
            pal = pal,
            onDismissRequest = { deleteTarget = null },
            title = {
                Text(
                    if (bn) "প্রোফাইল মুছবেন?" else "Delete profile?",
                    style = pal.gradientHeadingStyle(18.sp, FontWeight.Bold),
                )
            },
            text = {
                Text(
                    if (bn) {
                        "\"${target.name}\" প্রোফাইল ও তার লাইব্রেরি, Continue Watching মুছে যাবে।"
                    } else {
                        "\"${target.name}\" and its library and Continue Watching will be deleted."
                    },
                    color = pal.muted,
                )
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    deleteTarget = null
                    if (target.hasPin) {
                        vm.navigateTo(AccountDestination.ProfilePin(target.id, "delete"))
                    } else {
                        vm.deleteSubProfile(target.id, "") { }
                    }
                }) {
                    Text(if (bn) "মুছুন" else "Delete", color = pal.danger)
                }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { deleteTarget = null }) {
                    Text(if (bn) "বাতিল" else "Cancel", color = pal.text)
                }
            },
        )
    }
}

// ---- Add / edit profile ----

@Composable
private fun ProfileTextField(
    pal: AccountPalette,
    value: String,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    glyph: ZaynGlyph = ZaynGlyph.USERS,
    tile: Pair<Color, Color> = ZaynTiles.profiles,
    onChange: (String) -> Unit,
) {
    // (v2.1.52) Same grouped language as Settings rows: radius-26
    // card-gradient field, colourful icon tile, 16dp inset.
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(pal.gradientCardBrush(), RoundedCornerShape(26.dp))
            .border(1.dp, pal.border, RoundedCornerShape(26.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZaynIconTile(glyph, tile)
        Spacer(Modifier.width(12.dp))
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(placeholder, color = pal.muted, fontSize = 15.sp)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = pal.text, fontSize = 15.sp),
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                visualTransformation = if (password) {
                    PasswordVisualTransformation()
                } else {
                    androidx.compose.ui.text.input.VisualTransformation.None
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun ProfileEditScreen(
    pal: AccountPalette,
    vm: AccountViewModel,
    id: String,
    onBack: () -> Unit,
) {
    val state by vm.uiState.collectAsState()
    val bn = state.isBengali
    val existing = state.profiles.profiles.firstOrNull { it.id == id }
    var name by remember(id) { mutableStateOf(existing?.name ?: "") }
    var avatar by remember(id) { mutableStateOf(existing?.avatar ?: "") }
    var photo by remember(id) { mutableStateOf<String?>(null) }
    var photoTouched by remember(id) { mutableStateOf(false) }
    var newPin by remember(id) { mutableStateOf("") }
    var currentPin by remember(id) { mutableStateOf("") }
    var makeDefault by remember(id) { mutableStateOf(existing?.isDefault ?: false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val staged = state.profiles.stagedPhoto
    LaunchedEffect(staged) {
        if (staged != null) {
            photo = staged
            photoTouched = true
            vm.clearStagedProfilePhoto()
        }
    }
    LaunchedEffect(existing?.id) {
        if (existing != null && name.isBlank()) {
            name = existing.name
            avatar = existing.avatar
            makeDefault = existing.isDefault
        }
    }
    val shownPhoto = when {
        photoTouched -> photo ?: ""
        existing != null -> existing.photo
        else -> ""
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .accountContentWidth(vm.formFactor)
            .padding(bottom = 112.dp),
    ) {
        AccountHeader(
            pal,
            when {
                existing == null -> if (bn) "নতুন প্রোফাইল" else "New profile"
                bn -> "প্রোফাইল সম্পাদনা"
                else -> "Edit profile"
            },
        )
        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ProfileAvatar(pal, name.ifBlank { "Z" }, avatar, shownPhoto, 96.dp)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { vm.requestSubProfilePhoto() }) {
                    Text(
                        if (bn) "নিজের ছবি দিন" else "Use my photo",
                        color = pal.accentText, fontWeight = FontWeight.Bold,
                    )
                }
                if (shownPhoto.isNotBlank()) {
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        photo = ""
                        photoTouched = true
                    }) {
                        Text(if (bn) "ছবি সরান" else "Remove photo", color = pal.text)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (bn) "অথবা একটি ছবি বেছে নিন" else "Or choose a picture",
                color = pal.muted, fontSize = 13.sp,
            )
            Spacer(Modifier.height(10.dp))
            PROFILE_AVATARS.chunked(6).forEach { rowAvatars ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    rowAvatars.forEach { av ->
                        // (Gradient look) Selected avatar gets the
                        // conic gradient ring; others a hairline.
                        Box(
                            // Single ring when selected, none
                            // otherwise — never ring + border.
                            modifier = Modifier.size(52.dp).clip(CircleShape)
                                .background(
                                    if (avatar == av && shownPhoto.isBlank()) {
                                        pal.gradientRingBrush()
                                    } else {
                                        pal.gradientChipBrush()
                                    },
                                    CircleShape,
                                )
                                .clickable {
                                    avatar = av
                                    photo = ""
                                    photoTouched = true
                                }
                                .padding(if (avatar == av && shownPhoto.isBlank()) 3.dp else 0.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(modifier = Modifier.fillMaxSize().clip(CircleShape)) {
                                AvatarDesign(pal, av.removePrefix("avatar:").toInt(), Modifier.fillMaxSize())
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            Spacer(Modifier.height(8.dp))
            ProfileTextField(
                pal, name,
                if (bn) "প্রোফাইলের নাম" else "Profile name",
            ) { name = it.take(40) }
            Spacer(Modifier.height(16.dp))
            SmokySettingsCard(pal, sideMargin = 0.dp) {
                AccountToggleRow(
                    pal,
                    if (bn) "ডিফল্ট প্রোফাইল" else "Default profile",
                    if (bn) {
                        "অ্যাপ খুললে এই প্রোফাইল খুলবে"
                    } else {
                        "This profile opens when the app starts"
                    },
                    makeDefault,
                ) { makeDefault = it }
            }
            Spacer(Modifier.height(16.dp))
            if (existing == null) {
                Text(
                    if (bn) "PIN লক (ইচ্ছে হলে)" else "PIN lock (optional)",
                    color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                ProfileTextField(
                    pal, newPin,
                    if (bn) "4–8 সংখ্যার PIN" else "4–8 digit PIN",
                    KeyboardType.NumberPassword, password = true, glyph = ZaynGlyph.LOCK,
                ) { newPin = it.filter { c -> c.isDigit() }.take(8) }
            } else if (existing.hasPin) {
                Text(
                    if (bn) "PIN লক চালু আছে" else "PIN lock is on",
                    color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                ProfileTextField(
                    pal, currentPin,
                    if (bn) "বর্তমান PIN" else "Current PIN",
                    KeyboardType.NumberPassword, password = true, glyph = ZaynGlyph.LOCK,
                ) { currentPin = it.filter { c -> c.isDigit() }.take(8) }
                Spacer(Modifier.height(8.dp))
                ProfileTextField(
                    pal, newPin,
                    if (bn) "নতুন PIN" else "New PIN",
                    KeyboardType.NumberPassword, password = true, glyph = ZaynGlyph.LOCK,
                ) { newPin = it.filter { c -> c.isDigit() }.take(8) }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            vm.setSubProfilePin(existing.id, currentPin, newPin) {
                                currentPin = ""
                                newPin = ""
                                vm.toast(if (bn) "PIN বদলে গেছে" else "PIN changed")
                            }
                        },
                        enabled = currentPin.isNotBlank() && newPin.length >= 4,
                    ) {
                        Text(
                            if (bn) "PIN বদলান" else "Change PIN",
                            color = pal.accentText, fontWeight = FontWeight.Bold,
                        )
                    }
                    TextButton(
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            vm.setSubProfilePin(existing.id, currentPin, "") {
                                currentPin = ""
                                newPin = ""
                                vm.toast(if (bn) "PIN সরানো হয়েছে" else "PIN removed")
                            }
                        },
                        enabled = currentPin.isNotBlank(),
                    ) {
                        Text(if (bn) "PIN সরান" else "Remove PIN", color = pal.text)
                    }
                }
            } else {
                Text(
                    if (bn) "PIN লক বসান" else "Set a PIN lock",
                    color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                ProfileTextField(
                    pal, newPin,
                    if (bn) "4–8 সংখ্যার PIN" else "4–8 digit PIN",
                    KeyboardType.NumberPassword, password = true, glyph = ZaynGlyph.LOCK,
                ) { newPin = it.filter { c -> c.isDigit() }.take(8) }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        vm.setSubProfilePin(existing.id, "", newPin) {
                            newPin = ""
                            vm.toast(if (bn) "PIN বসানো হয়েছে" else "PIN set")
                        }
                    },
                    enabled = newPin.length >= 4,
                ) {
                    Text(
                        if (bn) "PIN বসান" else "Set PIN",
                        color = pal.accentText, fontWeight = FontWeight.Bold,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            AccountPrimaryButton(
                pal,
                if (bn) "সেভ করুন" else "Save",
                enabled = name.isNotBlank() && !state.profiles.busy,
            ) {
                if (existing == null) {
                    vm.createSubProfile(
                        name.trim(), avatar,
                        if (photoTouched) photo ?: "" else "",
                        newPin,
                    ) { newId ->
                        if (makeDefault && newId.isNotBlank()) {
                            vm.setDefaultSubProfile(newId, newPin)
                        }
                        onBack()
                    }
                } else {
                    vm.updateSubProfile(
                        existing.id, name.trim(), avatar,
                        if (photoTouched) photo else null,
                        "",
                    ) {
                        if (makeDefault && !existing.isDefault) {
                            vm.setDefaultSubProfile(existing.id)
                        }
                        onBack()
                    }
                }
            }
            if (existing != null && state.profiles.profiles.size > 1) {
                Spacer(Modifier.height(10.dp))
                AccountDangerButton(
                    pal,
                    if (bn) "এই প্রোফাইল মুছুন" else "Delete this profile",
                ) { confirmDelete = true }
            }
        }
    }
    if (confirmDelete && existing != null) {
        AccountGradientDialog(
            pal = pal,
            onDismissRequest = { confirmDelete = false },
            title = {
                Text(
                    if (bn) "প্রোফাইল মুছবেন?" else "Delete profile?",
                    style = pal.gradientHeadingStyle(18.sp, FontWeight.Bold),
                )
            },
            text = {
                Text(
                    if (bn) {
                        "\"${existing.name}\" প্রোফাইল ও তার সব সেভ করা কনটেন্ট মুছে যাবে।"
                    } else {
                        "\"${existing.name}\" and all its saved content will be deleted."
                    },
                    color = pal.muted,
                )
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    confirmDelete = false
                    vm.deleteSubProfile(existing.id, "") { onBack() }
                }) {
                    Text(if (bn) "মুছুন" else "Delete", color = pal.danger)
                }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { confirmDelete = false }) {
                    Text(if (bn) "বাতিল" else "Cancel", color = pal.text)
                }
            },
        )
    }
}

// ---- PIN pad ----

@Composable
fun ProfilePinScreen(
    pal: AccountPalette,
    vm: AccountViewModel,
    id: String,
    action: String,
    onBack: () -> Unit,
) {
    val state by vm.uiState.collectAsState()
    val bn = state.isBengali
    val profile = state.profiles.profiles.firstOrNull { it.id == id }
    var pin by remember(id) { mutableStateOf("") }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var showForgot by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadProfiles() }

    fun submit() {
        if (pin.length < 4) return
        when (action) {
            "edit" -> {
                // Verify by attempting the edit gate in the engine:
                // update with the same values only succeeds with the
                // right PIN for a non-active locked profile.
                val p = profile ?: return
                vm.rememberVerifiedPin(p.id, pin)
                vm.updateSubProfile(p.id, p.name, p.avatar, null, pin) {
                    vm.replaceTop(AccountDestination.ProfileEdit(p.id))
                }
            }
            "delete" -> vm.deleteSubProfile(id, pin) { onBack() }
            "default" -> vm.setDefaultSubProfile(id, pin) { onBack() }
            "removepin" -> vm.setSubProfilePin(id, pin, "") {
                vm.toast(if (bn) "PIN সরানো হয়েছে" else "PIN removed")
                vm.loadProfiles()
                onBack()
            }
            else -> vm.switchSubProfile(id, pin) { vm.goHome() }
        }
        pin = ""
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .accountContentWidth(vm.formFactor)
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 36.dp, bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (profile != null) {
            ProfileAvatar(pal, profile.name, profile.avatar, profile.photo, 88.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                profile.name,
                style = pal.gradientHeadingStyle(20.sp, FontWeight.ExtraBold),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(12.dp))
        ZaynIconTile(ZaynGlyph.LOCK, ZaynTiles.profiles)
        Spacer(Modifier.height(8.dp))
        Text(
            when {
                action == "delete" && bn -> "PIN দিলে এই প্রোফাইল মুছে যাবে"
                action == "delete" -> "Enter PIN to delete this profile"
                bn -> "PIN দিন"
                else -> "Enter PIN"
            },
            color = if (action == "delete") pal.danger else pal.muted,
            fontSize = 15.sp,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(maxOf(4, pin.length)) { i ->
                Box(
                    modifier = Modifier.size(14.dp).clip(CircleShape)
                        .background(
                            if (i < pin.length) pal.gradientSelectedBrush()
                            else pal.gradientChipBrush(),
                            CircleShape,
                        )
                        .border(1.dp, pal.border, CircleShape),
                )
            }
        }
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            Text(error!!, color = pal.danger, fontSize = 14.sp)
        }
        Spacer(Modifier.height(24.dp))
        val keys = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("", "0", "⌫"),
        )
        keys.forEach { rowKeys ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                rowKeys.forEach { key ->
                    Box(
                        modifier = Modifier.size(72.dp).clip(CircleShape)
                            .background(
                                if (key.isEmpty()) {
                                    androidx.compose.ui.graphics.Brush.linearGradient(
                                        listOf(Color.Transparent, Color.Transparent),
                                    )
                                } else {
                                    pal.gradientChipBrush()
                                },
                                CircleShape,
                            )
                            .then(
                                if (key.isEmpty()) {
                                    Modifier
                                } else {
                                    Modifier.border(1.dp, pal.border, CircleShape)
                                        .clickable {
                                            error = null
                                            if (key == "⌫") {
                                                pin = pin.dropLast(1)
                                            } else if (pin.length < 8) {
                                                pin += key
                                            }
                                        }
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            key, color = pal.text, fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        AccountPrimaryButton(
            pal,
            if (bn) "খুলুন" else "Unlock",
            enabled = pin.length >= 4 && !state.profiles.busy,
        ) { submit() }
        Spacer(Modifier.height(8.dp))
        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { showForgot = true }) {
            Text(
                if (bn) "PIN ভুলে গেছেন?" else "Forgot PIN?",
                color = pal.muted,
            )
        }
    }
    if (showForgot) {
        ForgotPinDialog(pal, vm, id, bn) { showForgot = false }
    }
}

@Composable
private fun ForgotPinDialog(
    pal: AccountPalette,
    vm: AccountViewModel,
    profileId: String,
    bn: Boolean,
    onDismiss: () -> Unit,
) {
    var sentTo by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AccountGradientDialog(
        pal = pal,
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (bn) "PIN রিসেট করুন" else "Reset PIN",
                style = pal.gradientHeadingStyle(18.sp, FontWeight.Bold),
            )
        },
        text = {
            Column {
                Text(
                    if (sentTo == null) {
                        if (bn) {
                            "আপনার অ্যাকাউন্টের ইমেইলে একটি কোড পাঠানো হবে।"
                        } else {
                            "A code will be sent to your account email."
                        }
                    } else {
                        if (bn) {
                            "$sentTo ঠিকানায় কোড পাঠানো হয়েছে। কোডটি দিন।"
                        } else {
                            "Code sent to $sentTo. Enter it below."
                        }
                    },
                    color = pal.muted, fontSize = 14.sp, lineHeight = 19.sp,
                )
                if (sentTo != null) {
                    Spacer(Modifier.height(12.dp))
                    ProfileTextField(
                        pal, code,
                        if (bn) "6 সংখ্যার কোড" else "6-digit code",
                        KeyboardType.NumberPassword, password = false, glyph = ZaynGlyph.LOCK,
                    ) { code = it.filter { c -> c.isDigit() }.take(6) }
                }
                if (message != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(message!!, color = pal.danger, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.heightIn(min = 48.dp),
                enabled = !busy && (sentTo == null || code.length == 6),
                onClick = {
                    busy = true
                    message = null
                    if (sentTo == null) {
                        vm.requestPinResetOtp { ok, info ->
                            busy = false
                            if (ok) sentTo = info else message = info
                        }
                    } else {
                        vm.verifyPinResetOtp(profileId, code) { ok, info ->
                            busy = false
                            if (ok) {
                                onDismiss()
                                vm.toast(
                                    if (bn) {
                                        "PIN সরানো হয়েছে — এখন ঢুকতে পারবেন"
                                    } else {
                                        "PIN removed — you can enter now"
                                    },
                                )
                                vm.loadProfiles()
                            } else {
                                message = info
                            }
                        }
                    }
                },
            ) {
                Text(
                    if (sentTo == null) {
                        if (bn) "কোড পাঠান" else "Send code"
                    } else {
                        if (bn) "যাচাই করুন" else "Verify"
                    },
                    color = if (!busy && (sentTo == null || code.length == 6)) pal.accentText else pal.muted, fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onDismiss) {
                Text(if (bn) "বাতিল" else "Cancel", color = pal.text)
            }
        },
    )
}
