package app.netlify.zaynplay.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray

/**
 * (Phase 3) Settings hub + sub-pages, Profile, Backup, Restore,
 * Downloads, Updater screens.
 *
 * Source: the v31 Settings IIFE (HTML:12523-14970), renderers §5.3,
 * EngineStore defaults (EngineStore.kt:100-213). Rows are derived
 * from the audited §5.3 inventory — NOT from the PICK map (audit
 * R-7: the UI-removed `player` pick must not reappear). No
 * `settingsReset` row (audit R-8: engine arm exists, no UI caller).
 * Strict single-language rule (audit §5.7): the screen renders in
 * the selected language only — the literals here follow the HTML's
 * Bengali/English as written; no mixed rows are added.
 *
 * Providers (D1, Phase 6; v2.1.25 Fix 5): native — the hub tile
 * goes DIRECTLY to the native Providers list
 * (AccountNav.Go("providers-webview")); there is no intermediate
 * page. The stale "g-provider" stack entry (persisted across
 * process death) is redirected the same way in SettingsPageScreen.
 */
private val LANGS = listOf(
    "English", "বাংলা", "हिन्दी", "मराठी", "తెలుగు", "தமிழ்",
    "ગુજરાતી", "اردو", "ಕನ್ನಡ", "ଓଡ଼ିଆ", "മലയാളം",
)

/**
 * (v2.1.25 Fix 3) Smoky Settings typography — ONE scale for the hub
 * and every sub-page. Each size belongs to exactly one role; the
 * hub's preview-#19 sizes are the anchors and do not change.
 *  Page title      20sp Bold (ExtraBold: hub profile name)
 *  Row label       16sp Medium (AccountRow title, slider label)
 *  Option label    15sp Regular, Bold when selected (dropdown rows,
 *                  Disclaimer body, Backup/Restore intro)
 *  Row value       14sp Regular (PickRow current value, Cache sizes,
 *                  StatusText/ErrorText, dock item label)
 *  Subtitle        13sp Regular (AccountRow subtitle, Last sync
 *                  lines, Preferred Media intro; section title is
 *                  13sp Bold)
 *  Caption         12sp Regular (hub footer, Logcat text; hub list
 *                  subtitle 12sp and tile badge 12sp Bold are
 *                  preview-verbatim)
 *  Hub-verbatim only: tile subtitle 11.5sp, hub email 12.5sp, search
 *                  input 13.5sp, chevron 19sp, avatar initial 38sp,
 *                  dock label 11sp, tile title 14sp Bold, list title
 *                  15sp Bold. Buttons keep their shared sizes
 *                  (primary 16sp Bold, secondary/danger 15sp —
 *                  AccountComponents, also used by Login/Downloads).
 */
/**
 * (v2.1.26 Fix 1) BIG obvious selection indicator — replaces the
 * 15/16sp filled/hollow circle text glyphs (too small to tell selected from
 * unselected). Selected: 24dp filled accent circle with a white
 * checkmark; unselected: 24dp clear hollow circle (2dp muted
 * ring). Smoky tokens only. Used by PickRow dropdown items and
 * LanguagePage rows.
 */
@Composable
private fun SelectionIndicator(pal: AccountPalette, selected: Boolean) {
    Box(
        modifier = Modifier.size(24.dp)
            .background(if (selected) pal.accent else Color.Transparent, CircleShape)
            .border(2.dp, if (selected) pal.accent else pal.muted, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Text("✓", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PickRow(
    pal: AccountPalette, vm: AccountViewModel, key: String, title: String,
    subtitle: String? = null, options: List<String>, labels: List<String>? = null,
) {
    val current = vm.settingString(key, options.firstOrNull() ?: "")
    var expanded by remember { mutableStateOf(false) }
    // (v2.1.26 Fix 4) REAL M3 DropdownMenu popup overlay anchored
    // to the row — the old inline `if (expanded)` expanding panel
    // is gone. (Fix 5) The value shows ONCE, as the trailing accent
    // text + ▾; the subtitle is shown only when the caller passes
    // one that adds real info (no caller does today — the old
    // `subtitle ?: current` duplicated the value in muted grey
    // under the title AND in orange as the trailing value).
    Box {
        AccountRow(pal, title, subtitle, onClick = { expanded = true }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(current, color = pal.accentText, fontSize = 14.sp)
                Text(
                    " ▾",
                    color = pal.muted, fontSize = 14.sp,
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = pal.card,
        ) {
            options.forEachIndexed { i, opt ->
                val label = labels?.getOrNull(i) ?: opt
                val selected = opt == current
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SelectionIndicator(pal, selected)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                label,
                                color = if (selected) pal.accentText else pal.text,
                                fontSize = 15.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    },
                    onClick = {
                        vm.setSetting(key, opt)
                        expanded = false
                    },
                    // (Fix 1) Selected-row highlight: accent-tinted
                    // background behind the selected option.
                    modifier = Modifier.background(
                        if (selected) pal.accent.copy(alpha = 0.12f) else Color.Transparent,
                    ),
                )
            }
        }
    }
}

@Composable
private fun MultiRow(
    pal: AccountPalette, vm: AccountViewModel, key: String, title: String, options: List<String>,
) {
    val current = try {
        vm.uiState.value.settings?.optJSONArray(key)?.let { arr ->
            (0 until arr.length()).map { arr.optString(it, "") }
        } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }
    var expanded by remember { mutableStateOf(false) }
    // (v2.1.26 Fix 4) REAL M3 DropdownMenu popup overlay anchored
    // to the row — the old inline `if (expanded)` expanding panel
    // is gone. (Fix 5) The value shows ONCE, as the subtitle
    // (the joined list is too long for a trailing slot); the
    // trailing is just ▾. (Fix 1) Checked options get the
    // accent-tinted selected-row highlight + bold label.
    Box {
        AccountRow(pal, title, current.joinToString(", ").ifBlank { "—" }, onClick = { expanded = true }) {
            Text(
                "▾",
                color = pal.muted, fontSize = 14.sp,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = pal.card,
        ) {
            options.forEach { opt ->
                val checked = current.contains(opt)
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    val next = if (current.contains(opt)) current - opt else current + opt
                                    vm.setSetting(key, JSONArray(next))
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = pal.accent,
                                    uncheckedColor = pal.muted,
                                    checkmarkColor = Color.White,
                                ),
                            )
                            Text(
                                opt,
                                color = if (checked) pal.accentText else pal.text,
                                fontSize = 15.sp,
                                fontWeight = if (checked) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    },
                    // Multi-select: the menu stays open so several
                    // options can be toggled; dismiss via Back /
                    // tapping outside.
                    onClick = {
                        val next = if (current.contains(opt)) current - opt else current + opt
                        vm.setSetting(key, JSONArray(next))
                    },
                    modifier = Modifier.background(
                        if (checked) pal.accent.copy(alpha = 0.12f) else Color.Transparent,
                    ),
                )
            }
        }
    }
}

@Composable
fun SettingsScaffold(
    pal: AccountPalette, vm: AccountViewModel, title: String, onBack: () -> Unit,
    // (v2.1.22) Smoky Noir: true for Settings sub-pages only.
    // (v2.1.25 Fix 4) ProfileScreen now passes smoky=true too — it
    // renders on the Smoky palette like every other Settings page.
    // The mesh is drawn only in dark mode (the preview is dark-only;
    // light mode keeps the standard light palette — no light Smoky
    // tokens are invented).
    smoky: Boolean = false,
    content: @Composable () -> Unit,
) {
    // pal.bg is Transparent for the smoky palette, so the mesh drawn
    // behind shows through; for the standard palette it is the usual bg.
    Box(modifier = Modifier.fillMaxSize()) {
        if (smoky && isSmokyDark()) SmokyMeshBackground(smokyDarkTokens())
        Column(modifier = Modifier.fillMaxSize().background(pal.bg)) {
            // (v2.1.25 Fix 8) No on-screen Back/Home buttons any more:
            // the header is the title only; system Back pops via
            // MainActivity → vm.popBack(). `onBack` stays in this
            // scaffold's signature (5 call sites) but is no longer
            // forwarded to the header.
            AccountHeader(pal, title)
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .accountContentWidth(vm.formFactor).padding(bottom = 8.dp),
            ) { content() }
            // (v2.1.25 Fix 3) The hub's floating dock on every Smoky
            // Settings page — same dock, same active item ("settings",
            // a no-op tap like on the hub). Backup/Restore/Updater use
            // this scaffold with smoky=true too (full-app audit), so
            // they get the mesh + dock like every other sub-page.
            if (smoky) {
                val dark = isSmokyDark()
                val tokens = if (dark) smokyDarkTokens() else null
                SmokyDock(
                    active = "settings",
                    onHome = { vm.goHome() },
                    onSearch = { vm.onNavigate(AccountNav.Go("search")) },
                    onLibrary = { vm.onNavigate(AccountNav.Go("library")) },
                    onDownloads = { vm.navigateTo(AccountDestination.Downloads) },
                    onSettings = {},
                    muted = pal.muted,
                    glassCard = pal.card,
                    line = pal.border,
                    gradient1 = if (dark) tokens!!.redOrange1 else Color(0xFFFF2D20),
                    gradient2 = if (dark) tokens!!.redOrange2 else Color(0xFFFF7A18),
                )
            }
        }
    }
}

@Composable
fun SettingsHubScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    // (v2.1.22) Smoky Noir #19 'Tiles + List' (the v2.1.20/21 theme
    // file is deleted — see SmokyNoir.kt). The preview's
    // EXACT structure, verbatim: centred profile (84px avatar, 20px
    // name, 12.5px email, no card), search pill (999px, 11/14px
    // padding, 13.5px), 4 tiles in a 2-col grid (14px padding, 14px
    // title, 11.5px subtitle, 44px icon + 2px amber underline, no
    // chevron) + 4 list rows as individual 16px-radius cards (12px
    // padding, 15px title, 12px subtitle, 19px chevron), footer
    // 'Zayn Play • v2.1.23' (12px), floating 5-item dock. NO art
    // header, NO 'Settings' section title, NO Profile/Backup/Restore/
    // Downloads/Updater hub rows — none of those are in #19 (every one
    // of those destinations stays reachable: Profile via the profile
    // card, Downloads via the dock, Backup/Restore/Updater via the
    // 'Updates and Backup' page). Dark mode renders the preview's
    // exact tokens; light mode keeps the standard light palette.
    val dark = isSmokyDark()
    val tokens = if (dark) smokyDarkTokens() else null
    val spal = if (dark) smokyAccountPalette(tokens!!) else pal
    val state = vm.uiState.value
    var query by remember { mutableStateOf("") }
    // Preferred Media count for the tile badge (EngineStore 'media'
    // default is 17 types; the preview shows '17 selected').
    val mediaCount = try {
        vm.uiState.value.settings?.optJSONArray("media")?.length() ?: 17
    } catch (e: Exception) {
        17
    }
    data class HubMenu(val title: String, val subtitle: String, val page: String, val icon: SmokyIconKind, val badge: String? = null, val onClick: (() -> Unit)? = null)
    val tiles = listOf(
        HubMenu("General", "App language, downloads, ISP bypass", "g-gen", SmokyIconKind.SLIDERS),
        // (v2.1.25 Fix 5) Providers goes DIRECTLY to the native list —
        // no intermediate page (ProviderPage is deleted).
        HubMenu("Providers", "Add repos, turn providers on or off", "g-provider", SmokyIconKind.GRID,
            onClick = { vm.onNavigate(AccountNav.Go("providers-webview")) }),
        HubMenu("Playback", "Playback, subtitles, gestures, cache", "g-play", SmokyIconKind.PLAY_CIRCLE),
        HubMenu("Preferred Media", "Movies / series / anime priority", "g-media", SmokyIconKind.FILM, "$mediaCount selected"),
    )
    val rows = listOf(
        HubMenu("Look", "Theme, poster size, UI features", "g-look", SmokyIconKind.EYE),
        HubMenu("Language", "App Language", "g-lang", SmokyIconKind.GLOBE),
        HubMenu("Updates and Backup", "App updates, backup & restore", "g-upd", SmokyIconKind.DOWNLOADS),
        HubMenu("About", "About", "g-about", SmokyIconKind.INFO),
    )
    val q = query.trim()
    val tilesShown = tiles.filter { q.isBlank() || it.title.contains(q, ignoreCase = true) }
    val rowsShown = rows.filter { q.isBlank() || it.title.contains(q, ignoreCase = true) }
    val iconColor = if (dark) tokens!!.amber else spal.accentText
    val cardBg = spal.card
    val cardBorder = spal.border
    Box(modifier = Modifier.fillMaxSize()) {
        if (dark) SmokyMeshBackground(tokens!!)
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .accountContentWidth(vm.formFactor)
                    // (v2.1.23 Fix 6, refined: Home-aligned)
                    // Edge-to-edge: this column starts at y=0, so the
                    // profile header needs statusBarsPadding(). Column
                    // top is 10dp (was 16dp) — the avatar then starts
                    // at statusBar + 10dp, exactly Home's AppBar top.
                    // The mesh background stays full-bleed behind
                    // the bar.
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 8.dp),
            ) {
                // Centred profile (gallery .s-centre .prof: column,
                // centred, gap 10px; avatar 84px, name 20px/800,
                // email 12.5px muted). NO card — #19 has none.
                Column(
                    modifier = Modifier.fillMaxWidth().clickable {
                        if (state.signedIn) vm.navigateTo(AccountDestination.Profile)
                        else vm.navigateTo(AccountDestination.Login)
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val name = state.profile.profileName.ifBlank { "Zayn" }
                    // (v2.1.25 Fix 4-ext) Same photo Home shows:
                    // profile.photo is the profilePhoto data URL
                    // (loadSettings populates it on hub entry); the
                    // centred initial shows only when no photo is set.
                    SmokyProfilePhoto(state.profile.photo, name.firstOrNull()?.toString() ?: "Z")
                    Spacer(Modifier.height(10.dp))
                    Text(
                        name,
                        color = spal.text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        if (state.signedIn) state.signedInEmail else "Not signed in — tap to sign in",
                        color = spal.muted, fontSize = 12.5.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                // Search pill (gallery .sch: margin-top 14px, padding
                // 11/14px, radius 999px, 13.5px, 18px icon).
                TextField(
                    value = query, onValueChange = { query = it },
                    placeholder = { Text("Search settings... e.g. subtitles, colour, downloads") },
                    leadingIcon = { SmokyIcon(SmokyIconKind.SEARCH, spal.muted, size = 18.dp) },
                    singleLine = true,
                    shape = RoundedCornerShape(999.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = cardBg,
                        unfocusedContainerColor = cardBg,
                        disabledContainerColor = cardBg,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        focusedTextColor = spal.text,
                        unfocusedTextColor = spal.text,
                        cursorColor = spal.accent,
                        focusedPlaceholderColor = spal.muted,
                        unfocusedPlaceholderColor = spal.muted,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.5.sp),
                )
                // Tiles: 2-col grid, gap 10px, margin-top 14px.
                // Tile (gallery .rows.tiles .row): column, flex-start,
                // gap 10px, padding 14px, 16px-radius card, 1px line
                // border; title 14px bold, subtitle 11.5px muted;
                // value badge 12px/700 amber, card bg, 5/9px padding,
                // 99px radius, 1px line border; NO chevron.
                if (tilesShown.isNotEmpty()) {
                    Column(modifier = Modifier.padding(top = 14.dp)) {
                        tilesShown.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                pair.forEach { menu ->
                                    Box(
                                        modifier = Modifier.weight(1f)
                                            .background(cardBg, RoundedCornerShape(16.dp))
                                            .border(1.dp, cardBorder, RoundedCornerShape(16.dp))
                                            .clickable { menu.onClick?.invoke() ?: vm.navigateTo(AccountDestination.SettingsPage(menu.page)) }
                                            .padding(14.dp),
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            SmokyMenuIcon(menu.icon, iconColor)
                                            Column {
                                                Text(menu.title, color = spal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                                Text(menu.subtitle, color = spal.muted, fontSize = 11.5.sp, lineHeight = 15.5.sp, modifier = Modifier.padding(top = 2.dp))
                                            }
                                            if (menu.badge != null) {
                                                Text(
                                                    menu.badge,
                                                    color = if (dark) tokens!!.amber else spal.accentText,
                                                    fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                                    modifier = Modifier
                                                        .background(cardBg, RoundedCornerShape(99.dp))
                                                        .border(1.dp, cardBorder, RoundedCornerShape(99.dp))
                                                        .padding(horizontal = 9.dp, vertical = 5.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                // List rows (gallery .rows + .row): individual 16px
                // cards, gap 10px, margin-top 14px, padding 12px;
                // title 15px bold, subtitle 12px muted (line-height
                // 1.35), chevron 19px muted.
                if (rowsShown.isNotEmpty()) {
                    Column(
                        modifier = Modifier.padding(top = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowsShown.forEach { menu ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .background(cardBg, RoundedCornerShape(16.dp))
                                    .border(1.dp, cardBorder, RoundedCornerShape(16.dp))
                                    .clickable { menu.onClick?.invoke() ?: vm.navigateTo(AccountDestination.SettingsPage(menu.page)) }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SmokyMenuIcon(menu.icon, iconColor)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(menu.title, color = spal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    Text(menu.subtitle, color = spal.muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
                                }
                                Text("›", color = spal.muted, fontSize = 19.sp)
                            }
                        }
                    }
                }
                Text(
                    "Zayn Play • v2.1.26",
                    color = spal.muted, fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
                )
            }
            // Floating 5-item dock (preview .nav .n-float). Every
            // item navigates: Search/Library go through the account
            // nav seam (MainActivity routes them to Browse).
            SmokyDock(
                active = "settings",
                onHome = { vm.goHome() },
                onSearch = { vm.onNavigate(AccountNav.Go("search")) },
                onLibrary = { vm.onNavigate(AccountNav.Go("library")) },
                onDownloads = { vm.navigateTo(AccountDestination.Downloads) },
                onSettings = {},
                muted = spal.muted,
                glassCard = cardBg,
                line = cardBorder,
                gradient1 = if (dark) tokens!!.redOrange1 else Color(0xFFFF2D20),
                gradient2 = if (dark) tokens!!.redOrange2 else Color(0xFFFF7A18),
            )
        }
    }
}

@Composable
fun SettingsPageScreen(pal: AccountPalette, vm: AccountViewModel, page: String, onBack: () -> Unit) {
    // (v2.1.25 Fix 5) The intermediate Providers page is gone — the
    // hub tile goes straight to the native list. A stale restored
    // back stack (MainActivity persists composeAccountStack across
    // process death) can still hold "g-provider": redirect it the
    // same way instead of showing "Unknown page".
    if (page == "g-provider") {
        LaunchedEffect(Unit) { vm.onNavigate(AccountNav.Go("providers-webview")) }
        return
    }
    val title = when (page) {
        "g-play" -> "Playback"
        "play-subs" -> "Subtitles"
        "play-gesture" -> "Gestures"
        "play-cache" -> "Cache"
        "g-look" -> "Look"
        "g-lang" -> "Language"
        "g-upd" -> "Updates and Backup"
        "g-gen" -> "General"
        "g-media" -> "Preferred Media"
        "g-about" -> "About"
        "disclaimer" -> "Disclaimer"
        "logcat" -> "Log"
        else -> "Settings"
    }
    // (v2.1.22) Smoky Noir for every Settings sub-page.
    // (v2.1.23 Fix 16) The app is always dark — no light mode exists
    // any more, so fpal is always the Smoky dark palette.
    val dark = isSmokyDark()
    val fpal = if (dark) smokyAccountPalette(smokyDarkTokens()) else pal
    SettingsScaffold(fpal, vm, title, onBack, smoky = true) {
        when (page) {
            "g-play" -> PlaybackPage(fpal, vm)
            "play-subs" -> SubtitlesPage(fpal, vm)
            "play-gesture" -> GesturePage(fpal, vm)
            "play-cache" -> CachePage(fpal, vm)
            "g-look" -> LookPage(fpal, vm)
            "g-lang" -> LanguagePage(fpal, vm)
            "g-upd" -> UpdateBackupPage(fpal, vm)
            "g-gen" -> GeneralPage(fpal, vm)
            "g-media" -> PreferredMediaPage(fpal, vm)
            "g-about" -> AboutPage(fpal, vm)
            "disclaimer" -> DisclaimerPage(fpal)
            "logcat" -> LogcatPage(fpal, vm)
            else -> Text("Unknown page", color = fpal.text, modifier = Modifier.padding(16.dp))
        }
    }
}

@Composable
private fun PlaybackPage(pal: AccountPalette, vm: AccountViewModel) {
    SmokySettingsCard(pal) {
        Column {
            // rPlay (HTML:12868-12894). `player` is UI-removed v1.0.23
            // (audit R-7) — deliberately not offered here.
            PickRow(pal, vm, "mode", "সার্ভার বাছাই", options = listOf("auto", "manual"), labels = listOf("Auto — fastest server", "Manual — choose yourself"))
            PickRow(pal, vm, "res", "ভিডিওর মান", options = listOf("Auto", "4K", "2K", "1080p", "720p", "480p", "360p"))
            PickRow(pal, vm, "audio1", "First audio language", options = LANGS)
            PickRow(pal, vm, "audio2", "Second audio language", options = LANGS)
            PickRow(pal, vm, "audio3", "Third audio language", options = listOf("none") + LANGS)
            PickRow(pal, vm, "timeout", "সার্ভারের জন্য অপেক্ষা", options = listOf("Instant", "5s", "10s", "15s", "30s", "Unlimited"))
            PickRow(pal, vm, "reuseDur", "লিংক কতক্ষণ মনে রাখবে", options = listOf("1h", "6h", "24h", "7d"))
            PickRow(pal, vm, "srcPrio", "সোর্সের অগ্রাধিকার", options = listOf("quality", "speed"), labels = listOf("Quality first", "Speed first"))
            PickRow(pal, vm, "extApp", "External player app", options = listOf("VLC", "MX Player", "JustPlayer"))
            PickRow(pal, vm, "titleChars", "Title max length", options = listOf("30", "50", "80", "120", "0"))
            AccountToggleRow(pal, "Show info", null, vm.settingBool("showInfo", true)) { vm.setSetting("showInfo", it) }
            AccountToggleRow(pal, "Resume playback", null, vm.settingBool("resume", true)) { vm.setSetting("resume", it) }
            AccountToggleRow(pal, "Reuse links", null, vm.settingBool("reuse", true)) { vm.setSetting("reuse", it) }
            AccountRow(pal, "Subtitles", onClick = { vm.navigateTo(AccountDestination.SettingsPage("play-subs")) })
            AccountRow(pal, "Gestures", onClick = { vm.navigateTo(AccountDestination.SettingsPage("play-gesture")) })
            AccountRow(pal, "Cache", onClick = { vm.navigateTo(AccountDestination.SettingsPage("play-cache")) })
        }
    }
}

@Composable
private fun SubtitlesPage(pal: AccountPalette, vm: AccountViewModel) {
    // rSubs (HTML:12895-12906) + the EngineStore subtitle keys.
    SmokySettingsCard(pal) {
        Column {
            PickRow(pal, vm, "subLang", "Subtitle language", options = listOf("Off") + LANGS)
            PickRow(pal, vm, "subFilter", "Which subtitle languages", options = listOf("All") + LANGS)
            PickRow(pal, vm, "subSize", "Subtitle size", options = listOf("small", "medium", "large", "xlarge"))
            PickRow(pal, vm, "subColor", "Subtitle colour", options = listOf("সাদা", "হলুদ", "সবুজ", "আকাশি", "গোলাপি"))
            PickRow(pal, vm, "subStyle", "Subtitle style", options = listOf("outline", "shadow", "raised", "depressed", "none"))
            PickRow(pal, vm, "subPosV", "Subtitle position (vertical)", options = listOf("top", "middle", "bottom"))
            PickRow(pal, vm, "subPosH", "Subtitle position (horizontal)", options = listOf("left", "center", "right"))
        }
    }
}

@Composable
private fun GesturePage(pal: AccountPalette, vm: AccountViewModel) {
    // rGesture (HTML:12907-12917): seekAmt slider 5–60 step 5.
    // Commit on release (audit U-13: commit event unverified).
    SmokySettingsCard(pal) {
        Column {
            AccountToggleRow(pal, "Swipe to seek", null, vm.settingBool("gSwipeSeek", true)) { vm.setSetting("gSwipeSeek", it) }
            AccountToggleRow(pal, "Swipe brightness/volume", null, vm.settingBool("gSwipeBV", true)) { vm.setSetting("gSwipeBV", it) }
            AccountToggleRow(pal, "Double-tap to seek", null, vm.settingBool("gDtSeek", true)) { vm.setSetting("gDtSeek", it) }
            AccountToggleRow(pal, "Double-tap to pause", null, vm.settingBool("gDtPause", false)) { vm.setSetting("gDtPause", it) }
            AccountToggleRow(pal, "Hold for 2x speed", null, vm.settingBool("gHold2x", true)) { vm.setSetting("gHold2x", it) }
            val seek = try {
                vm.uiState.value.settings?.optInt("seekAmt", 10) ?: 10
            } catch (e: Exception) {
                10
            }
            var sliderVal by remember(seek) { mutableStateOf(seek.toFloat()) }
            Text("Seek amount: ${sliderVal.toInt()}s", color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 12.dp))
            Slider(
                value = sliderVal, onValueChange = { sliderVal = it },
                valueRange = 5f..60f, steps = 10,
                onValueChangeFinished = { vm.setSetting("seekAmt", sliderVal.toInt()) },
                // (v2.1.25 full-app audit) Explicit Smoky colours: the
                // bare Slider rendered the M3 default theme primary
                // (purple — no custom MaterialTheme/colorScheme exists
                // in the app). Thumb + active track are the palette
                // accent (amber #fb923c in dark Smoky); inactive track
                // is the palette line.
                colors = SliderDefaults.colors(
                    thumbColor = pal.accent,
                    activeTrackColor = pal.accent,
                    inactiveTrackColor = pal.border,
                ),
            )
        }
    }
}

@Composable
private fun CachePage(pal: AccountPalette, vm: AccountViewModel) {
    // rCache (HTML:12918-12961): buffer / bufDisk, clearCache row,
    // per-area breakdown from cacheSize().
    val info = vm.uiState.value.cacheInfo
    // (v2.1.25 Fix 5-ext) Load the sizes on open — the page's content
    // IS the breakdown, so "Show cache sizes" is a redundant tap.
    // The button stays as a manual retry if the load fails.
    LaunchedEffect(Unit) { vm.loadCacheInfo() }
    SmokySettingsCard(pal) {
        Column {
            PickRow(pal, vm, "buffer", "Buffering", options = listOf("verylow", "low", "normal", "high", "veryhigh"))
            PickRow(pal, vm, "bufDisk", "Disk buffer size", options = listOf("100 MB", "250 MB", "500 MB", "1 GB"))
            AccountRow(pal, "Clear cache", onClick = { vm.clearCache() })
            if (info != null) {
                Spacer(Modifier.height(8.dp))
                listOf("exoplayer", "posters", "http_cache", "subtitle", "updater", "db", "plugins", "downloads").forEach { area ->
                    val bytes = info.optLong(area, -1)
                    if (bytes >= 0) {
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(area, color = pal.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text(AccountStrings.formatBytes(bytes), color = pal.text, fontSize = 14.sp)
                        }
                    }
                }
            } else {
                TextButton(onClick = { vm.loadCacheInfo() }) { Text("Show cache sizes", color = pal.accentText) }
            }
        }
    }
}

@Composable
private fun LookPage(pal: AccountPalette, vm: AccountViewModel) {
    // rLook (HTML:12962-12980).
    // (v2.1.23 Fix 16) No Theme row and no Accent colour row: the app is
    // always Smoky Noir dark and the accent stays the default red
    // #e8261c. The rest of the Look page stays exactly as it was.
    SmokySettingsCard(pal) {
        Column {
            PickRow(pal, vm, "layout", "App layout", options = listOf("auto", "phone", "tablet", "tv"))
            AccountToggleRow(pal, "Titles under posters", null, vm.settingBool("bottomTitles", true)) { vm.setSetting("bottomTitles", it) }
            MultiRow(pal, vm, "posterUI", "What posters show", listOf("রেটিং", "সাল"))
            AccountToggleRow(pal, "Trending row", null, vm.settingBool("rowTrend", true)) { vm.setSetting("rowTrend", it) }
            AccountToggleRow(pal, "Continue Watching row", null, vm.settingBool("rowCW", true)) { vm.setSetting("rowCW", it) }
        }
    }
}

/** (v2.1.23 Fix 19) appLang is stored under its ENGLISH name
 * (EngineStore.APP_LANGS_11 — the validator rejects anything else, so
 * saving the native name "বাংলা" failed with "Could not save setting"
 * and Bengali could never be selected). LANGS shows native names; the
 * saved value is the English name at the same index. A stored native
 * name (e.g. from a cloud-sync restore that bypassed the validator)
 * still matches the indicator via the same index lookup. */
private val APP_LANG_ENGLISH = listOf(
    "English", "Bengali", "Hindi", "Marathi", "Telugu", "Tamil",
    "Gujarati", "Urdu", "Kannada", "Odia", "Malayalam",
)

@Composable
private fun LanguagePage(pal: AccountPalette, vm: AccountViewModel) {
    // g-lang (HTML:12990-13012): the 11-language list.
    val current = vm.settingString("appLang", "English")
    val currentEnglish = APP_LANG_ENGLISH.getOrNull(LANGS.indexOf(current)) ?: current
    SmokySettingsCard(pal) {
        Column {
            LANGS.forEachIndexed { index, lang ->
                val english = APP_LANG_ENGLISH.getOrNull(index) ?: lang
                val selected = english == currentEnglish
                // (v2.1.26 Fix 1) 24dp filled-circle + checkmark
                // indicator (was a 16sp circle text glyph) plus
                // the selected-row highlight (accent tint + bold).
                AccountRow(pal, lang, onClick = { vm.setSetting("appLang", english) }, highlight = selected) {
                    SelectionIndicator(pal, selected)
                }
            }
        }
    }
}

@Composable
private fun UpdateBackupPage(pal: AccountPalette, vm: AccountViewModel) {
    // rUpd (HTML:13563-13580).
    val backup = vm.uiState.value.backup
    val profile = vm.uiState.value.profile
    SmokySettingsCard(pal) {
        Column {
            AccountRow(pal, "Check for updates", "See if a new version is available", onClick = { vm.navigateTo(AccountDestination.Updater) })
            AccountToggleRow(pal, "Update notifications", null, vm.settingBool("updNotify", true)) { vm.setSetting("updNotify", it) }
            AccountToggleRow(pal, "Automatic plugin updates", null, vm.settingBool("plugAutoUpd", true)) { vm.setSetting("plugAutoUpd", it) }
            AccountRow(pal, "Back up now", "Save a backup file to Downloads", onClick = { vm.navigateTo(AccountDestination.Backup) })
            if (profile.lastBackup.isNotBlank()) {
                // (v2.1.25 Fix 4) Readable local date/time, not the raw
                // ISO string (AccountStrings.lastSyncDisplay).
                Text("Last cloud sync: ${AccountStrings.lastSyncDisplay(profile.lastBackup)}", color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
            }
            if (!backup.lastSyncError.isNullOrBlank()) {
                Text("Last sync error: ${backup.lastSyncError}", color = pal.danger, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
            }
            PickRow(pal, vm, "backupFreq", "Automatic backup", options = listOf("never", "daily", "weekly", "monthly"))
            AccountRow(pal, "Restore from backup", onClick = { vm.navigateTo(AccountDestination.Restore) })
            PickRow(pal, vm, "backupFolder", "Backup folder", options = listOf("/Zayn Play/Backup", "/Download/Zayn Play Backup", "/Documents/Zayn Play"))
            AccountRow(pal, "App log", onClick = { vm.navigateTo(AccountDestination.SettingsPage("logcat")) })
        }
    }
}

@Composable
private fun GeneralPage(pal: AccountPalette, vm: AccountViewModel) {
    // rGen (HTML:13581-13591).
    SmokySettingsCard(pal) {
        Column {
            PickRow(pal, vm, "dlQuality", "Download quality", options = listOf("Auto", "4K", "2K", "1080p", "720p", "480p"))
            AccountToggleRow(pal, "Wi-Fi only downloads", null, vm.settingBool("wifiOnly", false)) { vm.setSetting("wifiOnly", it) }
            AccountRow(pal, "Battery settings", "Open system battery settings", onClick = { vm.onNavigate(AccountNav.OpenBatterySettings) })
            PickRow(pal, vm, "dns", "Secure DNS", options = listOf("system", "cloudflare", "google", "adguard", "dnswatch", "quad9", "dnssb", "canadianshield"))
        }
    }
}

@Composable
private fun PreferredMediaPage(pal: AccountPalette, vm: AccountViewModel) {
    // (v2.1.22) Settings #19 'Preferred Media' tile: the EngineStore
    // 'media' key — 17 types by default (the preview's '17 selected').
    // A MultiRow over the exact default list; the count on the hub
    // tile badge is the live length of the same key.
    SmokySettingsCard(pal) {
        Column {
            Text(
                "Movies / series / anime priority",
                color = pal.muted, fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            MultiRow(
                pal, vm, "media", "Preferred Media",
                listOf(
                    "Movie", "AnimeMovie", "TvSeries", "Cartoon", "Anime", "OVA",
                    "Torrent", "Documentary", "AsianDrama", "Live", "Others", "Music",
                    "AudioBook", "CustomMedia", "Audio", "Podcast", "Video",
                ),
            )
        }
    }
}

@Composable
private fun AboutPage(pal: AccountPalette, vm: AccountViewModel) {
    // rAbout (HTML:13619-13649): version row, website/GitHub links,
    // disclaimer, developer Samim Mandal. NO developer email row.
    SmokySettingsCard(pal) {
        Column {
            AccountRow(pal, "Version", "Zayn Play v2.1.26 (2126)")
            AccountRow(pal, "Website", "github.com/TheSMandal/zayn-play")
            AccountRow(pal, "Developer", "Samim Mandal")
            AccountRow(pal, "Disclaimer", onClick = { vm.navigateTo(AccountDestination.SettingsPage("disclaimer")) })
        }
    }
}

@Composable
private fun DisclaimerPage(pal: AccountPalette) {
    SmokySettingsCard(pal) {
        Text(
            "Zayn Play is a streaming app. Content is provided by third-party providers; " +
                "Zayn Play does not host any media. Use is at your own discretion.",
            color = pal.text, fontSize = 15.sp,
        )
    }
}

@Composable
private fun LogcatPage(pal: AccountPalette, vm: AccountViewModel) {
    // rLogcat (HTML:13757-13769).
    val text = vm.uiState.value.logcatText
    // (v2.1.25 Fix 5-ext) Load the log on open — the page's content
    // IS the log, so "tap Refresh" is a redundant tap. The button
    // stays as a manual refresh.
    LaunchedEffect(Unit) { vm.loadLogcat(200) }
    SmokySettingsCard(pal) {
        Column {
            TextButton(onClick = { vm.loadLogcat(200) }) { Text("Refresh log", color = pal.accentText) }
            Text(
                text.ifBlank { "No log lines yet — tap Refresh." },
                color = pal.text, fontSize = 12.sp,
            )
        }
    }
}

@Composable
fun ProfileScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    // rProfile (HTML:13656-13750). Standing field order (audit §4.2):
    // Name, Email id, Mobile number, Date of birth, Sex LAST.
    // Missing value shows —; the row is never hidden (HTML:13708-13715).
    // (v2.1.25 Fix 4) Smoky palette like every other Settings page
    // (smoky=true — the old plain-black + green-accent look is gone),
    // round profile photo at the top, readable Last sync. Field order
    // and all logic are unchanged — presentation only.
    val state = vm.uiState.value
    val profile = state.profile
    var editing by remember { mutableStateOf(false) }
    var editName by remember(profile.profileName) { mutableStateOf(profile.profileName) }
    // Same palette derivation as SettingsPageScreen (v2.1.23 Fix 16:
    // the app is always dark, so fpal is always the Smoky palette).
    val dark = isSmokyDark()
    val fpal = if (dark) smokyAccountPalette(smokyDarkTokens()) else pal
    val displayName = profile.profileName.ifBlank { "Zayn" }
    SettingsScaffold(fpal, vm, "Profile", onBack, smoky = true) {
        SmokySettingsCard(fpal) {
            Column {
                if (!state.signedIn) {
                    Text("Not signed in", color = fpal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    AccountPrimaryButton(fpal, "Sign in") { vm.navigateTo(AccountDestination.Login) }
                } else {
                    // Round photo at the top, hub avatar logic: the
                    // real photo when set, else the centred initial.
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        SmokyProfilePhoto(profile.photo, displayName.firstOrNull()?.toString() ?: "Z")
                        Spacer(Modifier.height(10.dp))
                        Text(
                            displayName,
                            color = fpal.text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    fun disp(v: String) = v.ifBlank { "—" }
                    AccountRow(fpal, "Name", disp(profile.name))
                    AccountRow(fpal, "Email id", disp(profile.email))
                    AccountRow(fpal, "Mobile number", disp(profile.mobile))
                    AccountRow(fpal, "Date of birth", disp(AccountStrings.dobDisplay(profile.dobIso)))
                    AccountRow(fpal, "Sex", when (profile.sex) {
                        "male" -> "Male"
                        "female" -> "Female"
                        else -> disp(profile.sex)
                    })
                    Spacer(Modifier.height(12.dp))
                    if (editing) {
                        OutlinedTextField(
                            value = editName, onValueChange = { editName = it },
                            label = { Text("Display name") }, singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = fpal.accent,
                                unfocusedBorderColor = fpal.border,
                                focusedLabelColor = fpal.accent,
                                unfocusedLabelColor = fpal.muted,
                                focusedTextColor = fpal.text,
                                unfocusedTextColor = fpal.text,
                                cursorColor = fpal.accent,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        AccountPrimaryButton(fpal, "Save") {
                            vm.saveProfile(editName.trim(), null, removePhoto = false)
                            editing = false
                        }
                        Spacer(Modifier.height(8.dp))
                        AccountSecondaryButton(fpal, "Change photo") { vm.onNavigate(AccountNav.PickProfilePhoto) }
                        Spacer(Modifier.height(8.dp))
                        AccountDangerButton(fpal, "Remove photo") { vm.removeProfilePhoto() }
                        Spacer(Modifier.height(8.dp))
                        AccountSecondaryButton(fpal, "Cancel") { editing = false }
                    } else {
                        AccountSecondaryButton(fpal, "Edit name / photo") { editing = true }
                    }
                    Spacer(Modifier.height(16.dp))
                    AccountPrimaryButton(fpal, if (state.backup.syncing) "Syncing…" else "Sync now") { vm.syncNow() }
                    if (profile.lastBackup.isNotBlank()) {
                        // Readable local date/time, not the raw ISO string.
                        StatusText(fpal, "Last sync: ${AccountStrings.lastSyncDisplay(profile.lastBackup)}")
                    }
                    if (!state.backup.lastSyncError.isNullOrBlank()) {
                        ErrorText(fpal, "Last sync error: ${state.backup.lastSyncError}")
                    }
                    Spacer(Modifier.height(12.dp))
                    AccountDangerButton(fpal, "Sign out") { vm.signOut() }
                }
            }
        }
    }
}
