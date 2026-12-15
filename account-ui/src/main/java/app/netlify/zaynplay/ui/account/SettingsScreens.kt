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
 * (v2.1.27 Fix 3) One spec per Settings option list. The spec is
 * the SINGLE source of truth for a row's key, title, options and
 * labels: the parent-page row (PickRow/MultiRow) and its dedicated
 * option page (OptionListPage) both read the same spec, so the two
 * can never drift apart. `multi` = multi-select (JSONArray value,
 * toggled per tap, page stays open); otherwise single-select
 * (String value, tap saves, page stays open — the LanguagePage
 * pattern). Navigation reuses the existing destination:
 * SettingsPage("opt:<key>") — a plain string, so it round-trips
 * through the process-death stack encode/decode with no changes to
 * AccountModels / AccountViewModel / AccountUiHost, and
 * onDestinationEntered already loadSettings()s every SettingsPage.
 */
private data class OptionSpec(
    val key: String,
    val title: String,
    val options: List<String>,
    val labels: List<String>? = null,
    val multi: Boolean = false,
)

// Playback page (rPlay).
private val OPT_MODE = OptionSpec("mode", "সার্ভার বাছাই", listOf("auto", "manual"), listOf("Auto — fastest server", "Manual — choose yourself"))
private val OPT_RES = OptionSpec("res", "ভিডিওর মান", listOf("Auto", "4K", "2K", "1080p", "720p", "480p", "360p"))
private val OPT_AUDIO1 = OptionSpec("audio1", "First audio language", LANGS)
private val OPT_AUDIO2 = OptionSpec("audio2", "Second audio language", LANGS)
private val OPT_AUDIO3 = OptionSpec("audio3", "Third audio language", listOf("none") + LANGS)
private val OPT_TIMEOUT = OptionSpec("timeout", "সার্ভারের জন্য অপেক্ষা", listOf("Instant", "5s", "10s", "15s", "30s", "Unlimited"))
private val OPT_REUSE_DUR = OptionSpec("reuseDur", "লিংক কতক্ষণ মনে রাখবে", listOf("1h", "6h", "24h", "7d"))
private val OPT_SRC_PRIO = OptionSpec("srcPrio", "সোর্সের অগ্রাধিকার", listOf("quality", "speed"), listOf("Quality first", "Speed first"))
private val OPT_EXT_APP = OptionSpec("extApp", "External player app", listOf("VLC", "MX Player", "JustPlayer"))
private val OPT_TITLE_CHARS = OptionSpec("titleChars", "Title max length", listOf("30", "50", "80", "120", "0"))
// Subtitles page (rSubs).
private val OPT_SUB_LANG = OptionSpec("subLang", "Subtitle language", listOf("Off") + LANGS)
private val OPT_SUB_FILTER = OptionSpec("subFilter", "Which subtitle languages", listOf("All") + LANGS)
private val OPT_SUB_SIZE = OptionSpec("subSize", "Subtitle size", listOf("small", "medium", "large", "xlarge"))
private val OPT_SUB_COLOR = OptionSpec("subColor", "Subtitle colour", listOf("সাদা", "হলুদ", "সবুজ", "আকাশি", "গোলাপি"))
private val OPT_SUB_STYLE = OptionSpec("subStyle", "Subtitle style", listOf("outline", "shadow", "raised", "depressed", "none"))
private val OPT_SUB_POS_V = OptionSpec("subPosV", "Subtitle position (vertical)", listOf("top", "middle", "bottom"))
private val OPT_SUB_POS_H = OptionSpec("subPosH", "Subtitle position (horizontal)", listOf("left", "center", "right"))
// Cache page (rCache).
private val OPT_BUFFER = OptionSpec("buffer", "Buffering", listOf("verylow", "low", "normal", "high", "veryhigh"))
private val OPT_BUF_DISK = OptionSpec("bufDisk", "Disk buffer size", listOf("100 MB", "250 MB", "500 MB", "1 GB"))
// Look page (rLook).
private val OPT_LAYOUT = OptionSpec("layout", "App layout", listOf("auto", "phone", "tablet", "tv"))
private val OPT_POSTER_UI = OptionSpec("posterUI", "What posters show", listOf("রেটিং", "সাল"), multi = true)
// Updates and Backup page (rUpd).
private val OPT_BACKUP_FREQ = OptionSpec("backupFreq", "Automatic backup", listOf("never", "daily", "weekly", "monthly"))
private val OPT_BACKUP_FOLDER = OptionSpec("backupFolder", "Backup folder", listOf("/Zayn Play/Backup", "/Download/Zayn Play Backup", "/Documents/Zayn Play"))
// General page (rGen).
private val OPT_DL_QUALITY = OptionSpec("dlQuality", "Download quality", listOf("Auto", "4K", "2K", "1080p", "720p", "480p"))
private val OPT_DNS = OptionSpec("dns", "Secure DNS", listOf("system", "cloudflare", "google", "adguard", "dnswatch", "quad9", "dnssb", "canadianshield"))
// Preferred Media page.
private val OPT_MEDIA = OptionSpec(
    "media", "Preferred Media",
    listOf(
        "Movie", "AnimeMovie", "TvSeries", "Cartoon", "Anime", "OVA",
        "Torrent", "Documentary", "AsianDrama", "Live", "Others", "Music",
        "AudioBook", "CustomMedia", "Audio", "Podcast", "Video",
    ),
    multi = true,
)

private val OPTION_SPEC_BY_KEY = listOf(
    OPT_MODE, OPT_RES, OPT_AUDIO1, OPT_AUDIO2, OPT_AUDIO3, OPT_TIMEOUT,
    OPT_REUSE_DUR, OPT_SRC_PRIO, OPT_EXT_APP, OPT_TITLE_CHARS,
    OPT_SUB_LANG, OPT_SUB_FILTER, OPT_SUB_SIZE, OPT_SUB_COLOR,
    OPT_SUB_STYLE, OPT_SUB_POS_V, OPT_SUB_POS_H,
    OPT_BUFFER, OPT_BUF_DISK,
    OPT_LAYOUT, OPT_POSTER_UI,
    OPT_BACKUP_FREQ, OPT_BACKUP_FOLDER,
    OPT_DL_QUALITY, OPT_DNS,
    OPT_MEDIA,
).associateBy { it.key }

/**
 * (v2.1.25 Fix 3) Smoky Settings typography — ONE scale for the hub
 * and every sub-page. Each size belongs to exactly one role; the
 * hub's preview-#19 sizes are the anchors and do not change.
 *  Page title      20sp Bold (ExtraBold: hub profile name)
 *  Row label       16sp Medium (AccountRow title, slider label)
 *  Option label    15sp Regular, Bold when selected (option-page rows,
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
 * ring). Smoky tokens only. Used by every option-list row
 * (OptionRow: LanguagePage + all Fix 3 option pages).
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

/**
 * (v2.1.27 Fix 2 + Fix 3) THE option-list row — the one place a
 * title is ever paired with a SelectionIndicator. Every option
 * page (LanguagePage + every OptionListPage) builds its rows
 * through here, so the Fix 2 optical centring
 * (AccountRow.opticalCenterTitle) and the selected-row highlight
 * apply to all of them identically. `selected` drives both the
 * indicator and the highlight; for multi-select specs it means
 * "checked".
 */
@Composable
private fun OptionRow(pal: AccountPalette, label: String, selected: Boolean, onClick: () -> Unit) {
    AccountRow(pal, label, onClick = onClick, highlight = selected, opticalCenterTitle = true) {
        SelectionIndicator(pal, selected)
    }
}

/**
 * (v2.1.27 Fix 3) NO popups in Settings any more — the v2.1.26
 * M3 DropdownMenu popup (Fix 4) is REVERSED by the owner's
 * explicit decision. A PickRow is now a plain row that opens its
 * dedicated option page (SettingsPage("opt:<key>")), exactly the
 * LanguagePage pattern: full page, option list, SelectionIndicator
 * + selected-row highlight, title at top. The row still shows the
 * current value ONCE, as the trailing accent text + ▾ (v2.1.26
 * Fix 5 — the value is never duplicated as a subtitle), and the ▾
 * stays so users know the row opens. Save behaviour is identical:
 * the option page calls vm.setSetting(key, opt) on tap.
 */
@Composable
private fun PickRow(pal: AccountPalette, vm: AccountViewModel, spec: OptionSpec) {
    val current = vm.settingString(spec.key, spec.options.firstOrNull() ?: "")
    AccountRow(pal, spec.title, null, onClick = { vm.navigateTo(AccountDestination.SettingsPage("opt:${spec.key}")) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(current, color = pal.accentText, fontSize = 14.sp)
            Text(
                " ▾",
                color = pal.muted, fontSize = 14.sp,
            )
        }
    }
}

/**
 * (v2.1.27 Fix 3) Multi-select twin of PickRow: same no-popup
 * rule, same dedicated option page. The row shows the joined
 * selection ONCE, as the subtitle (too long for the trailing
 * slot); the trailing is just ▾. The option page toggles the
 * JSONArray per tap and stays open, so several options can be
 * toggled in one visit — the old popup's stay-open behaviour,
 * kept. Save behaviour is identical (vm.setSetting(key, JSONArray)).
 */
@Composable
private fun MultiRow(pal: AccountPalette, vm: AccountViewModel, spec: OptionSpec) {
    val current = try {
        vm.uiState.value.settings?.optJSONArray(spec.key)?.let { arr ->
            (0 until arr.length()).map { arr.optString(it, "") }
        } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }
    AccountRow(pal, spec.title, current.joinToString(", ").ifBlank { "—" }, onClick = { vm.navigateTo(AccountDestination.SettingsPage("opt:${spec.key}")) }) {
        Text(
            "▾",
            color = pal.muted, fontSize = 14.sp,
        )
    }
}

/**
 * (v2.1.27 Fix 3) The dedicated option page for one OptionSpec —
 * the LanguagePage pattern, reused for every PickRow/MultiRow.
 * Title at top comes from SettingsPageScreen (spec.title); the
 * list is the spec's options with the SelectionIndicator +
 * selected-row highlight (OptionRow, incl. the Fix 2 optical
 * centring). Single-select: tap saves via vm.setSetting and the
 * page stays open (LanguagePage behaviour — Back returns to the
 * parent page). Multi-select: tap toggles the option in the
 * JSONArray, page stays open. Labels show where the spec defines
 * them; the saved value is always the raw option string.
 */
@Composable
private fun OptionListPage(pal: AccountPalette, vm: AccountViewModel, spec: OptionSpec) {
    SmokySettingsCard(pal) {
        Column {
            if (spec.multi) {
                val current = try {
                    vm.uiState.value.settings?.optJSONArray(spec.key)?.let { arr ->
                        (0 until arr.length()).map { arr.optString(it, "") }
                    } ?: emptyList()
                } catch (e: Exception) {
                    emptyList()
                }
                spec.options.forEach { opt ->
                    val checked = current.contains(opt)
                    OptionRow(pal, opt, checked) {
                        val next = if (current.contains(opt)) current - opt else current + opt
                        vm.setSetting(spec.key, JSONArray(next))
                    }
                }
            } else {
                val current = vm.settingString(spec.key, spec.options.firstOrNull() ?: "")
                spec.options.forEachIndexed { i, opt ->
                    val label = spec.labels?.getOrNull(i) ?: opt
                    val selected = opt == current
                    OptionRow(pal, label, selected) {
                        vm.setSetting(spec.key, opt)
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
    // 'Zayn Play • v2.1.28' (12px), floating 5-item dock. NO art
    // header, NO 'Settings' section title, NO Profile/Backup/Restore/
    // Downloads/Updater hub rows — none of those are in #19 (every one
    // of those destinations stays reachable: Profile via the profile
    // card, Downloads via the dock, Backup/Restore via the
    // 'Backup & Restore' page, Updater via the hub "Update" row).
    // Dark mode renders the preview's exact tokens; light mode keeps
    // the standard light palette.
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
        // (v2.1.27 Fix 5a) "Update" goes DIRECTLY to the Updater
        // screen (which has the "check your update" option) — no
        // intermediate menu. "Backup & Restore" keeps the old
        // g-upd page (now without the update-check row).
        HubMenu("Update", "Check for updates, see what's new", "g-upd", SmokyIconKind.DOWNLOADS,
            onClick = { vm.navigateTo(AccountDestination.Updater) }),
        HubMenu("Backup & Restore", "Back up & restore your data", "g-upd", SmokyIconKind.DOWNLOADS),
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
                    "Zayn Play • v2.1.28",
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
        "g-upd" -> "Backup & Restore"
        "g-gen" -> "General"
        "g-media" -> "Preferred Media"
        "g-about" -> "About"
        "disclaimer" -> "Disclaimer"
        "logcat" -> "Log"
        // (v2.1.27 Fix 3) Option-list pages: title is the spec's
        // title (the row's title). Unknown "opt:" keys fall through
        // to "Settings" + the "Unknown page" body below.
        else -> OPTION_SPEC_BY_KEY[page.removePrefix("opt:")]?.title ?: "Settings"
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
            else -> {
                // (v2.1.27 Fix 3) Option-list pages render here.
                val spec = OPTION_SPEC_BY_KEY[page.removePrefix("opt:")]
                if (page.startsWith("opt:") && spec != null) OptionListPage(fpal, vm, spec)
                else Text("Unknown page", color = fpal.text, modifier = Modifier.padding(16.dp))
            }
        }
    }
}

@Composable
private fun PlaybackPage(pal: AccountPalette, vm: AccountViewModel) {
    SmokySettingsCard(pal) {
        Column {
            // rPlay (HTML:12868-12894). `player` is UI-removed v1.0.23
            // (audit R-7) — deliberately not offered here.
            PickRow(pal, vm, OPT_MODE)
            PickRow(pal, vm, OPT_RES)
            PickRow(pal, vm, OPT_AUDIO1)
            PickRow(pal, vm, OPT_AUDIO2)
            PickRow(pal, vm, OPT_AUDIO3)
            PickRow(pal, vm, OPT_TIMEOUT)
            PickRow(pal, vm, OPT_REUSE_DUR)
            PickRow(pal, vm, OPT_SRC_PRIO)
            PickRow(pal, vm, OPT_EXT_APP)
            PickRow(pal, vm, OPT_TITLE_CHARS)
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
            PickRow(pal, vm, OPT_SUB_LANG)
            PickRow(pal, vm, OPT_SUB_FILTER)
            PickRow(pal, vm, OPT_SUB_SIZE)
            PickRow(pal, vm, OPT_SUB_COLOR)
            PickRow(pal, vm, OPT_SUB_STYLE)
            PickRow(pal, vm, OPT_SUB_POS_V)
            PickRow(pal, vm, OPT_SUB_POS_H)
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
            PickRow(pal, vm, OPT_BUFFER)
            PickRow(pal, vm, OPT_BUF_DISK)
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
            PickRow(pal, vm, OPT_LAYOUT)
            AccountToggleRow(pal, "Titles under posters", null, vm.settingBool("bottomTitles", true)) { vm.setSetting("bottomTitles", it) }
            MultiRow(pal, vm, OPT_POSTER_UI)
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
                // (v2.1.27 Fix 2) OptionRow: the title is optically
                // centred against the indicator (see AccountRow).
                OptionRow(pal, lang, selected) { vm.setSetting("appLang", english) }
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
            // (v2.1.27 Fix 5a) No "Check for updates" row here any
            // more — the hub "Update" row goes directly to the
            // Updater screen. This page is backup & restore only.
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
            PickRow(pal, vm, OPT_BACKUP_FREQ)
            AccountRow(pal, "Restore from backup", onClick = { vm.navigateTo(AccountDestination.Restore) })
            PickRow(pal, vm, OPT_BACKUP_FOLDER)
            AccountRow(pal, "App log", onClick = { vm.navigateTo(AccountDestination.SettingsPage("logcat")) })
        }
    }
}

@Composable
private fun GeneralPage(pal: AccountPalette, vm: AccountViewModel) {
    // rGen (HTML:13581-13591).
    SmokySettingsCard(pal) {
        Column {
            PickRow(pal, vm, OPT_DL_QUALITY)
            AccountToggleRow(pal, "Wi-Fi only downloads", null, vm.settingBool("wifiOnly", false)) { vm.setSetting("wifiOnly", it) }
            AccountRow(pal, "Battery settings", "Open system battery settings", onClick = { vm.onNavigate(AccountNav.OpenBatterySettings) })
            PickRow(pal, vm, OPT_DNS)
            // (v2.1.28 Fix 3) Reset settings — the engine arm existed
            // with no control. Same two-tap arm pattern as the
            // Providers delete confirm; exact AccountRow component.
            var resetArmed by remember { mutableStateOf(false) }
            AccountRow(
                pal,
                if (resetArmed) "Tap again — settings will reset" else "Reset settings",
                "Restore all settings to defaults",
                onClick = {
                    if (resetArmed) {
                        resetArmed = false
                        vm.resetSettings()
                    } else {
                        resetArmed = true
                    }
                },
            )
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
            MultiRow(pal, vm, OPT_MEDIA)
        }
    }
}

@Composable
private fun AboutPage(pal: AccountPalette, vm: AccountViewModel) {
    // rAbout (HTML:13619-13649): version row, website/GitHub links,
    // disclaimer, developer Samim Mandal. NO developer email row.
    SmokySettingsCard(pal) {
        Column {
            AccountRow(pal, "Version", "Zayn Play v2.1.28 (2128)")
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
    val context = androidx.compose.ui.platform.LocalContext.current
    SmokySettingsCard(pal) {
        Column {
            Row {
                TextButton(onClick = { vm.loadLogcat(200) }) { Text("Refresh log", color = pal.accentText) }
                // (v2.1.28 Fix 3) Copy the log + crash report so it can
                // be sent for diagnosis (text selection is suppressed
                // app-wide, so without this the report is unshareable).
                TextButton(onClick = {
                    try {
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Zayn Play log", text))
                        vm.toast("Log copied")
                    } catch (e: Exception) {
                        vm.toast("Could not copy log")
                    }
                }) { Text("Copy log", color = pal.accentText) }
            }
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
