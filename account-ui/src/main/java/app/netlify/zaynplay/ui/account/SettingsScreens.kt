package app.netlify.zaynplay.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
 * Providers page (D1, Phase 6): native — the hub shows a row that
 * opens the native Providers screens.
 */
private val LANGS = listOf(
    "English", "বাংলা", "हिन्दी", "मराठी", "తెలుగు", "தமிழ்",
    "ગુજરાતી", "اردو", "ಕನ್ನಡ", "ଓଡ଼ିଆ", "മലയാളം",
)
private val ACCENTS = listOf(
    "#e8261c" to "লাল", "#16a34a" to "সবুজ", "#2563eb" to "নীল", "#7c3aed" to "বেগুনি",
    "#db2777" to "গোলাপি", "#ea580c" to "কমলা", "#0d9488" to "টিল", "#d97706" to "অ্যাম্বার",
)

@Composable
private fun PickRow(
    pal: AccountPalette, vm: AccountViewModel, key: String, title: String,
    subtitle: String? = null, options: List<String>, labels: List<String>? = null,
) {
    val current = vm.settingString(key, options.firstOrNull() ?: "")
    var expanded by remember { mutableStateOf(false) }
    Column {
        AccountRow(pal, title, subtitle ?: current, onClick = { expanded = !expanded }) {
            Text(current, color = pal.accentText, fontSize = 14.sp)
        }
        if (expanded) {
            Column(modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)) {
                options.forEachIndexed { i, opt ->
                    val label = labels?.getOrNull(i) ?: opt
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            vm.setSetting(key, opt)
                            expanded = false
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (opt == current) "● " else "○ ", color = pal.accentText, fontSize = 15.sp)
                        Text(label, color = pal.text, fontSize = 15.sp)
                    }
                }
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
    Column {
        AccountRow(pal, title, current.joinToString(", ").ifBlank { "—" }, onClick = { expanded = !expanded })
        if (expanded) {
            Column(modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)) {
                options.forEach { opt ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            val next = if (current.contains(opt)) current - opt else current + opt
                            vm.setSetting(key, JSONArray(next))
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = current.contains(opt), onCheckedChange = {
                            val next = if (current.contains(opt)) current - opt else current + opt
                            vm.setSetting(key, JSONArray(next))
                        })
                        Text(opt, color = pal.text, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScaffold(
    pal: AccountPalette, vm: AccountViewModel, title: String, onBack: () -> Unit,
    // (v2.1.22) Smoky Noir: true for Settings sub-pages only.
    // ProfileScreen leaves it false and keeps the standard palette.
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
            AccountHeader(pal, title, onBack, onHome = { vm.goHome() })
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .accountContentWidth(vm.formFactor).padding(bottom = 8.dp),
            ) { content() }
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
    data class HubMenu(val title: String, val subtitle: String, val page: String, val icon: SmokyIconKind, val badge: String? = null)
    val tiles = listOf(
        HubMenu("General", "App language, downloads, ISP bypass", "g-gen", SmokyIconKind.SLIDERS),
        HubMenu("Providers", "Add repos, turn providers on or off", "g-provider", SmokyIconKind.GRID),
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
                    SmokyAvatar(name.firstOrNull()?.toString() ?: "Z")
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
                                            .clickable { vm.navigateTo(AccountDestination.SettingsPage(menu.page)) }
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
                                    .clickable { vm.navigateTo(AccountDestination.SettingsPage(menu.page)) }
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
                    "Zayn Play • v2.1.23",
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
    val title = when (page) {
        "g-play" -> "Playback"
        "play-subs" -> "Subtitles"
        "play-gesture" -> "Gestures"
        "play-cache" -> "Cache"
        "g-look" -> "Look"
        "accent" -> "Accent colour"
        "g-lang" -> "Language"
        "g-provider" -> "Providers"
        "g-upd" -> "Updates and Backup"
        "g-gen" -> "General"
        "g-media" -> "Preferred Media"
        "g-about" -> "About"
        "disclaimer" -> "Disclaimer"
        "logcat" -> "Log"
        else -> "Settings"
    }
    // (v2.1.22) Smoky Noir for every Settings sub-page (dark mode
    // only — light mode keeps the standard light palette).
    val dark = isSmokyDark()
    val fpal = if (dark) smokyAccountPalette(smokyDarkTokens()) else pal
    SettingsScaffold(fpal, vm, title, onBack, smoky = true) {
        when (page) {
            "g-play" -> PlaybackPage(fpal, vm)
            "play-subs" -> SubtitlesPage(fpal, vm)
            "play-gesture" -> GesturePage(fpal, vm)
            "play-cache" -> CachePage(fpal, vm)
            "g-look" -> LookPage(fpal, vm)
            "accent" -> AccentPage(fpal, vm)
            "g-lang" -> LanguagePage(fpal, vm)
            "g-provider" -> ProviderPage(fpal, vm)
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
            Text("Seek amount: ${sliderVal.toInt()}s", color = pal.text, fontSize = 16.sp, modifier = Modifier.padding(top = 12.dp))
            Slider(
                value = sliderVal, onValueChange = { sliderVal = it },
                valueRange = 5f..60f, steps = 10,
                onValueChangeFinished = { vm.setSetting("seekAmt", sliderVal.toInt()) },
            )
        }
    }
}

@Composable
private fun CachePage(pal: AccountPalette, vm: AccountViewModel) {
    // rCache (HTML:12918-12961): buffer / bufDisk, clearCache row,
    // per-area breakdown from cacheSize().
    val info = vm.uiState.value.cacheInfo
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
    SmokySettingsCard(pal) {
        Column {
            PickRow(pal, vm, "theme", "Theme", options = listOf("system", "dark", "light"))
            AccountRow(pal, "Accent colour", vm.settingString("primaryColor", "#e8261c"), onClick = { vm.navigateTo(AccountDestination.SettingsPage("accent")) })
            PickRow(pal, vm, "layout", "App layout", options = listOf("auto", "phone", "tablet", "tv"))
            AccountToggleRow(pal, "Titles under posters", null, vm.settingBool("bottomTitles", true)) { vm.setSetting("bottomTitles", it) }
            MultiRow(pal, vm, "posterUI", "What posters show", listOf("রেটিং", "সাল"))
            AccountToggleRow(pal, "Trending row", null, vm.settingBool("rowTrend", true)) { vm.setSetting("rowTrend", it) }
            AccountToggleRow(pal, "Continue Watching row", null, vm.settingBool("rowCW", true)) { vm.setSetting("rowCW", it) }
        }
    }
}

@Composable
private fun AccentPage(pal: AccountPalette, vm: AccountViewModel) {
    // rAccent (HTML:12981-12989): the 8-colour picker. The accent is
    // the `primaryColor` settings key (HTML:14402).
    val current = vm.settingString("primaryColor", "#e8261c")
    SmokySettingsCard(pal) {
        Column {
            ACCENTS.forEach { (hex, name) ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { vm.setSetting("primaryColor", hex) }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.size(28.dp)
                            .background(Color(android.graphics.Color.parseColor(hex)), RoundedCornerShape(8.dp)),
                    )
                    Text(
                        (if (hex == current) "● " else "○ ") + name + "  ($hex)",
                        color = pal.text, fontSize = 16.sp, modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LanguagePage(pal: AccountPalette, vm: AccountViewModel) {
    // g-lang (HTML:12990-13012): the 11-language list.
    SmokySettingsCard(pal) {
        Column {
            LANGS.forEach { lang ->
                val current = vm.settingString("appLang", "English")
                AccountRow(pal, lang, onClick = { vm.setSetting("appLang", lang) }) {
                    Text(if (lang == current) "●" else "○", color = pal.accentText, fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
private fun ProviderPage(pal: AccountPalette, vm: AccountViewModel) {
    // D1 (Phase 3, superseded Phase 6): Providers is native — this
    // row opens the native Providers screens (MainActivity routes it).
    SmokySettingsCard(pal) {
        Column {
            Text(
                "Providers are managed on the Providers page.",
                color = pal.text, fontSize = 16.sp,
            )
            Spacer(Modifier.height(12.dp))
            AccountPrimaryButton(pal, "Open Providers page") {
                vm.onNavigate(AccountNav.Go("providers-webview"))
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
                Text("Last cloud sync: ${profile.lastBackup}", color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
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
            AccountRow(pal, "Version", "Zayn Play v2.1.23 (2123)")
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
    val state = vm.uiState.value
    val profile = state.profile
    var editing by remember { mutableStateOf(false) }
    var editName by remember(profile.profileName) { mutableStateOf(profile.profileName) }
    SettingsScaffold(pal, vm, "Profile", onBack) {
        AccountCard(pal) {
            Column {
                if (!state.signedIn) {
                    Text("Not signed in", color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    AccountPrimaryButton(pal, "Sign in") { vm.navigateTo(AccountDestination.Login) }
                } else {
                    fun disp(v: String) = v.ifBlank { "—" }
                    AccountRow(pal, "Name", disp(profile.name))
                    AccountRow(pal, "Email id", disp(profile.email))
                    AccountRow(pal, "Mobile number", disp(profile.mobile))
                    AccountRow(pal, "Date of birth", disp(AccountStrings.dobDisplay(profile.dobIso)))
                    AccountRow(pal, "Sex", when (profile.sex) {
                        "male" -> "Male"
                        "female" -> "Female"
                        else -> disp(profile.sex)
                    })
                    Spacer(Modifier.height(12.dp))
                    if (editing) {
                        OutlinedTextField(
                            value = editName, onValueChange = { editName = it },
                            label = { Text("Display name") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        AccountPrimaryButton(pal, "Save") {
                            vm.saveProfile(editName.trim(), null, removePhoto = false)
                            editing = false
                        }
                        Spacer(Modifier.height(8.dp))
                        AccountSecondaryButton(pal, "Change photo") { vm.onNavigate(AccountNav.PickProfilePhoto) }
                        Spacer(Modifier.height(8.dp))
                        AccountDangerButton(pal, "Remove photo") { vm.removeProfilePhoto() }
                        Spacer(Modifier.height(8.dp))
                        AccountSecondaryButton(pal, "Cancel") { editing = false }
                    } else {
                        AccountSecondaryButton(pal, "Edit name / photo") { editing = true }
                    }
                    Spacer(Modifier.height(16.dp))
                    AccountPrimaryButton(pal, if (state.backup.syncing) "Syncing…" else "Sync now") { vm.syncNow() }
                    if (profile.lastBackup.isNotBlank()) {
                        StatusText(pal, "Last sync: ${profile.lastBackup}")
                    }
                    if (!state.backup.lastSyncError.isNullOrBlank()) {
                        ErrorText(pal, "Last sync error: ${state.backup.lastSyncError}")
                    }
                    Spacer(Modifier.height(12.dp))
                    AccountDangerButton(pal, "Sign out") { vm.signOut() }
                }
            }
        }
    }
}
