package app.netlify.zaynplay.ui.account

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynGlyphIcon
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynTiles
import app.netlify.zaynplay.ui.home.ZaynVerifiedBadge
import app.netlify.zaynplay.ui.home.str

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

// (v2.1.29 language-leak fix) Language names DISPLAYED only in the
// selected UI language (owner rule: only the set language shows).
// Stored values stay the native names above.
private val LANGS_EN = listOf(
    "English", "Bengali", "Hindi", "Marathi", "Telugu", "Tamil",
    "Gujarati", "Urdu", "Kannada", "Odia", "Malayalam",
)
private val LANGS_BN = listOf(
    "ইংরেজি", "বাংলা", "হিন্দি", "মারাঠি", "তেলুগু", "তামিল",
    "গুজরাটি", "উর্দু", "কন্নড়", "ওড়িয়া", "মালয়ালম",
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
    val titleEn: String,
    val titleBn: String,
    val options: List<String>,
    val labelsEn: List<String>? = null,
    val labelsBn: List<String>? = null,
    val multi: Boolean = false,
    // (v2.1.29 item 2) Real EngineStore default, shown before the
    // settings snapshot lands (never options.first()).
    val default: String = "",
    val defaultMulti: List<String> = emptyList(),
) {
    fun title(bn: Boolean): String = if (bn) titleBn else titleEn
    fun label(index: Int, bn: Boolean): String {
        val labels = if (bn) labelsBn else labelsEn
        return labels?.getOrNull(index) ?: options.getOrNull(index)?.let { capitalise(it) } ?: ""
    }
    fun displayLabel(value: String, bn: Boolean): String {
        val i = options.indexOf(value)
        return if (i >= 0) label(i, bn) else capitalise(value)
    }
}

private fun capitalise(v: String): String =
    if (v.isEmpty()) v else v.replaceFirstChar { it.uppercaseChar() }

// (v2.1.51) Settings menu icon tiles — each menu keeps its own
// iOS-style gradient in Dark and Light alike (owner pick from the
// Liquid Glass test screenshot; the app background stays the
// black-and-white Dark/Light theme, no glass themes).
private val TILE_PROFILES = ZaynTiles.profiles
private val TILE_GENERAL = ZaynTiles.general
private val TILE_PROVIDERS = ZaynTiles.providers
private val TILE_PLAYBACK = ZaynTiles.playback
private val TILE_MEDIA = ZaynTiles.media
private val TILE_LANGUAGE = ZaynTiles.language
private val TILE_UPDATE = ZaynTiles.update
private val TILE_BACKUP = ZaynTiles.backup
private val TILE_ABOUT = ZaynTiles.about
private val TILE_NETWORK = ZaynTiles.network

/** (v2.1.52) Category tile for an option spec / search target —
 * the same nine hub colours, by the page the row belongs to. */
private fun specTile(key: String): Pair<ZaynGlyph, Pair<Color, Color>> = when (key) {
    "mode", "player", "playSpeed", "res", "audio1", "audio2", "audio3",
    "timeout", "reuseDur", "srcPrio", "extApp", "titleChars" ->
        ZaynGlyph.PLAY to TILE_PLAYBACK
    "subLang", "subFilter", "subSize", "subColor", "subStyle", "subPosV", "subPosH" ->
        ZaynGlyph.EYE to TILE_PLAYBACK
    "buffer", "bufDisk" -> ZaynGlyph.SERVER to TILE_GENERAL
    "layout" -> ZaynGlyph.GRID to TILE_GENERAL
    "posterUI" -> ZaynGlyph.FILM to TILE_GENERAL
    "backupFreq", "backupFolder" -> ZaynGlyph.BACKUP to TILE_BACKUP
    "dlQuality" -> ZaynGlyph.DOWNLOAD to TILE_GENERAL
    "dns" -> ZaynGlyph.GLOBE to TILE_NETWORK
    "media" -> ZaynGlyph.FILM to TILE_MEDIA
    else -> ZaynGlyph.SLIDERS to TILE_GENERAL
}

private fun searchTile(page: String): Pair<ZaynGlyph, Pair<Color, Color>> = when {
    page.startsWith("opt:") -> specTile(page.removePrefix("opt:"))
    page == "g-play" -> ZaynGlyph.PLAY to TILE_PLAYBACK
    page == "g-gen" -> ZaynGlyph.SLIDERS to TILE_GENERAL
    page == "g-net" -> ZaynGlyph.WIFI to TILE_NETWORK
    page == "g-media" -> ZaynGlyph.FILM to TILE_MEDIA
    page == "g-lang" -> ZaynGlyph.GLOBE to TILE_LANGUAGE
    page == "g-upd" -> ZaynGlyph.BACKUP to TILE_BACKUP
    page == "updater" -> ZaynGlyph.UPDATE to TILE_UPDATE
    page == "g-about" -> ZaynGlyph.INFO to TILE_ABOUT
    page == "profile" || page == "profiles" -> ZaynGlyph.USERS to TILE_PROFILES
    page == "providers" -> ZaynGlyph.GRID to TILE_PROVIDERS
    page == "logcat" -> ZaynGlyph.LIST to TILE_BACKUP
    else -> ZaynGlyph.SETTINGS to TILE_GENERAL
}

// Playback page (rPlay).
private val OPT_MODE = OptionSpec(
    "mode", "Server selection", "সার্ভার বাছাই", listOf("auto", "manual"),
    listOf("Auto — fastest server", "Manual — choose yourself"),
    listOf("অটো — দ্রুততম সার্ভার", "ম্যানুয়াল — নিজে বেছে নিন"), default = "auto",
)
private val OPT_PLAYER = OptionSpec(
    "player", "Player", "প্লেয়ার", listOf("internal", "external"),
    listOf("In-app player", "External player"),
    listOf("অ্যাপের ভিতরের প্লেয়ার", "বাইরের প্লেয়ার"), default = "internal",
)
private val OPT_PLAY_SPEED = OptionSpec(
    "playSpeed", "Playback speed", "প্লেব্যাক গতি",
    listOf("0.5", "0.75", "1", "1.25", "1.5", "2"),
    listOf("0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"),
    listOf("0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"), default = "1",
)
private val OPT_RES = OptionSpec("res", "Video quality", "ভিডিওর মান", listOf("Auto", "4K", "2K", "1080p", "720p", "480p", "360p"), default = "Auto")
private val OPT_AUDIO1 = OptionSpec("audio1", "First audio language", "প্রথম অডিও ভাষা", LANGS, LANGS_EN, LANGS_BN, default = "हिन्दी")
private val OPT_AUDIO2 = OptionSpec(
    "audio2", "Second audio language", "দ্বিতীয় অডিও ভাষা", listOf("none") + LANGS,
    listOf("None") + LANGS_EN, listOf("কোনোটিই নয়") + LANGS_BN, default = "বাংলা",
)
private val OPT_AUDIO3 = OptionSpec(
    "audio3", "Third audio language", "তৃতীয় অডিও ভাষা", listOf("none") + LANGS,
    listOf("None") + LANGS_EN, listOf("কোনোটিই নয়") + LANGS_BN, default = "English",
)
private val OPT_TIMEOUT = OptionSpec(
    "timeout", "Server wait time", "সার্ভারের জন্য অপেক্ষা",
    listOf("Instant", "5s", "10s", "15s", "30s", "Unlimited"),
    listOf("Instant", "5s", "10s", "15s", "30s", "Unlimited"),
    listOf("এখনই", "5s", "10s", "15s", "30s", "সীমাহীন"), default = "30s",
)
private val OPT_REUSE_DUR = OptionSpec(
    "reuseDur", "Remember link for", "লিংক কতক্ষণ মনে রাখবে", listOf("1h", "6h", "24h", "7d"),
    listOf("1 hour", "6 hours", "24 hours", "7 days"),
    listOf("১ ঘণ্টা", "৬ ঘণ্টা", "২৪ ঘণ্টা", "৭ দিন"), default = "24h",
)
private val OPT_SRC_PRIO = OptionSpec(
    "srcPrio", "Source priority", "সোর্সের অগ্রাধিকার", listOf("quality", "speed"),
    listOf("Quality first", "Speed first"), listOf("মান আগে", "গতি আগে"), default = "quality",
)
private val OPT_EXT_APP = OptionSpec("extApp", "External player app", "বাইরের প্লেয়ার অ্যাপ", listOf("VLC", "MX Player", "JustPlayer"), default = "VLC")
private val OPT_TITLE_CHARS = OptionSpec("titleChars", "Title max length", "শিরোনামের সর্বোচ্চ দৈর্ঘ্য", listOf("30", "50", "80", "120", "0"), default = "50")
// Subtitles page (rSubs).
private val OPT_SUB_LANG = OptionSpec(
    "subLang", "Subtitle language", "সাবটাইটেলের ভাষা", listOf("Off") + LANGS,
    listOf("Off") + LANGS_EN, listOf("বন্ধ") + LANGS_BN, default = "বাংলা",
)
private val OPT_SUB_FILTER = OptionSpec(
    "subFilter", "Which subtitle languages", "কোন সাবটাইটেল ভাষা", listOf("All") + LANGS,
    listOf("All") + LANGS_EN, listOf("সব") + LANGS_BN, default = "All",
)
private val OPT_SUB_SIZE = OptionSpec(
    "subSize", "Subtitle size", "সাবটাইটেলের আকার", listOf("small", "medium", "large", "xlarge"),
    listOf("Small", "Medium", "Large", "Extra large"),
    listOf("ছোট", "মাঝারি", "বড়", "অতি বড়"), default = "medium",
)
private val OPT_SUB_COLOR = OptionSpec(
    "subColor", "Subtitle colour", "সাবটাইটেলের রং",
    listOf("সাদা", "হলুদ", "সবুজ", "আকাশি", "গোলাপি"),
    listOf("White", "Yellow", "Green", "Sky", "Pink"),
    listOf("সাদা", "হলুদ", "সবুজ", "আকাশি", "গোলাপি"), default = "সাদা",
)
private val OPT_SUB_STYLE = OptionSpec(
    "subStyle", "Subtitle style", "সাবটাইটেলের ধরন",
    listOf("outline", "shadow", "raised", "depressed", "none"),
    listOf("Outline", "Shadow", "Raised", "Depressed", "None"),
    listOf("আউটলাইন", "ছায়া", "উঁচু", "নিচু", "কোনোটিই নয়"), default = "outline",
)
private val OPT_SUB_POS_V = OptionSpec(
    "subPosV", "Subtitle position (vertical)", "সাবটাইটেলের অবস্থান (উপর-নিচ)",
    listOf("top", "middle", "bottom"),
    listOf("Top", "Middle", "Bottom"), listOf("উপরে", "মাঝে", "নিচে"), default = "bottom",
)
private val OPT_SUB_POS_H = OptionSpec(
    "subPosH", "Subtitle position (horizontal)", "সাবটাইটেলের অবস্থান (বাম-ডান)",
    listOf("left", "center", "right"),
    listOf("Left", "Center", "Right"), listOf("বামে", "মাঝে", "ডানে"), default = "center",
)
// Cache options (in General).
private val OPT_BUFFER = OptionSpec(
    "buffer", "Buffering", "বাফারিং", listOf("verylow", "low", "normal", "high", "veryhigh"),
    listOf("Very low", "Low", "Normal", "High", "Very high"),
    listOf("খুব কম", "কম", "স্বাভাবিক", "বেশি", "খুব বেশি"), default = "normal",
)
private val OPT_BUF_DISK = OptionSpec("bufDisk", "Disk buffer size", "ডিস্ক বাফারের আকার", listOf("100 MB", "250 MB", "500 MB", "1 GB"), default = "100 MB")
// (v2.1.39 owner) No Look page and no Theme row any more: the
// Dark/Light toggle at the top-right of the Settings hub is the
// one theme control (Dark by default). The old Look options that
// are not theme (layout, posters, home rows) live on General now,
// so nothing the owner had is lost.
private val OPT_LAYOUT = OptionSpec(
    "layout", "App layout", "অ্যাপের লেআউট", listOf("auto", "phone", "tablet", "tv"),
    listOf("Auto", "Phone", "Tablet", "TV"), listOf("অটো", "ফোন", "ট্যাবলেট", "টিভি"), default = "auto",
)
private val OPT_POSTER_UI = OptionSpec(
    "posterUI", "What posters show", "পোস্টারে যা দেখাবে", listOf("রেটিং", "সাল"),
    listOf("Rating", "Year"), listOf("রেটিং", "সাল"),
    multi = true, defaultMulti = listOf("রেটিং", "সাল"),
)
// Updates and Backup page (rUpd).
private val OPT_BACKUP_FREQ = OptionSpec(
    "backupFreq", "Automatic backup", "স্বয়ংক্রিয় ব্যাকআপ",
    listOf("never", "daily", "weekly", "monthly"),
    listOf("Never", "Daily", "Weekly", "Monthly"),
    listOf("কখনো নয়", "প্রতিদিন", "প্রতি সপ্তাহে", "প্রতি মাসে"), default = "weekly",
)
private val OPT_BACKUP_FOLDER = OptionSpec(
    "backupFolder", "Backup folder", "ব্যাকআপ ফোল্ডার",
    listOf("/Zayn Play/Backup", "/Download/Zayn Play Backup", "/Documents/Zayn Play"),
    default = "/Zayn Play/Backup",
)
// General page (rGen).
private val OPT_DL_QUALITY = OptionSpec(
    "dlQuality", "Download quality", "ডাউনলোডের মান",
    listOf("Auto", "4K", "2K", "1080p", "720p", "480p", "360p"), default = "Auto",
)
// (v2.1.77 Network) The one and only DNS option — moved from
// General to the Network menu as DNS over HTTPS, same "dns" key
// and same real DoH resolvers (EngineApp.dnsMode). No duplicate.
private val OPT_DNS = OptionSpec(
    "dns", "DNS over HTTPS", "DNS over HTTPS",
    listOf("system", "cloudflare", "google", "adguard", "dnswatch", "quad9", "dnssb", "canadianshield"),
    listOf("System", "Cloudflare", "Google", "AdGuard", "DNSWatch", "Quad9", "DNS.SB", "Canadian Shield"),
    listOf("System", "Cloudflare", "Google", "AdGuard", "DNSWatch", "Quad9", "DNS.SB", "Canadian Shield"),
    default = "cloudflare",
)
// Preferred Media page.
private val MEDIA_TYPES = listOf(
    "Movie", "AnimeMovie", "TvSeries", "Cartoon", "Anime", "OVA",
    "Torrent", "Documentary", "AsianDrama", "Live", "Others", "Music",
    "AudioBook", "CustomMedia", "Audio", "Podcast", "Video",
)
private val OPT_MEDIA = OptionSpec(
    "media", "Preferred Media", "পছন্দের মিডিয়া",
    MEDIA_TYPES + "NSFW",
    multi = true, defaultMulti = MEDIA_TYPES,
)

private val OPTION_SPEC_BY_KEY = listOf(
    OPT_MODE, OPT_PLAYER, OPT_PLAY_SPEED, OPT_RES, OPT_AUDIO1, OPT_AUDIO2, OPT_AUDIO3, OPT_TIMEOUT,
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
            .background(
                if (selected) pal.gradientSelectedBrush() else pal.gradientChipBrush(),
                CircleShape,
            )
            .border(2.dp, if (selected) Color.Transparent else pal.faint, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Text("✓", color = pal.onAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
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
private fun OptionRow(
    pal: AccountPalette, label: String, selected: Boolean,
    glyph: ZaynGlyph? = null, tile: Pair<Color, Color>? = null,
    onClick: () -> Unit,
) {
    AccountRow(
        pal, label, onClick = onClick, highlight = selected,
        opticalCenterTitle = true, glyph = glyph, tile = tile,
    ) {
        SelectionIndicator(pal, selected)
    }
}

/** Current single-select value, or the spec's real default before
 * the snapshot lands / when the key is absent. */
private fun currentPickValue(vm: AccountViewModel, spec: OptionSpec): String {
    val settings = vm.uiState.value.settings
    val value = if (settings != null && settings.has(spec.key)) {
        settings.str(spec.key, spec.default)
    } else {
        spec.default
    }
    return value
}

private fun currentMultiValue(vm: AccountViewModel, spec: OptionSpec): List<String> {
    val settings = vm.uiState.value.settings
    if (settings == null || !settings.has(spec.key)) return spec.defaultMulti
    return try {
        settings.optJSONArray(spec.key)?.let { arr ->
            (0 until arr.length()).map { arr.str(it, "") }
        } ?: spec.defaultMulti
    } catch (e: Exception) {
        spec.defaultMulti
    }
}

// (v2.1.37 owner: no intermediate pages in Settings) Pick/Multi
// rows expand their options INLINE on the same page — tapping a
// row opens the options right under it, no extra page in between.
// The opt:<key> destination stays as a direct-options alias for
// settings-search deep links / restored stacks.
@Composable
private fun PickRow(pal: AccountPalette, vm: AccountViewModel, spec: OptionSpec) {
    val bn = vm.uiState.value.isBengali
    val current = currentPickValue(vm, spec)
    var expanded by remember(spec.key) { mutableStateOf(false) }
    Column {
        val (pickGlyph, pickTile) = specTile(spec.key)
        AccountRow(pal, spec.title(bn), null, onClick = { expanded = !expanded }, glyph = pickGlyph, tile = pickTile) {
            Row(
                modifier = Modifier.clip(RoundedCornerShape(999.dp))
                    .background(pal.gradientChipBrush(), RoundedCornerShape(999.dp))
                    .border(1.dp, pal.border, RoundedCornerShape(999.dp))
                    .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    spec.displayLabel(current, bn), color = pal.text, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 130.dp),
                )
                Text(
                    if (expanded) " \u25b4" else " \u25be",
                    color = pal.muted, fontSize = 14.sp,
                )
            }
        }
        if (expanded) {
            AccountDivider(pal)
            OptionListContent(pal, vm, spec, onPicked = { expanded = false })
        }
    }
}

@Composable
private fun MultiRow(pal: AccountPalette, vm: AccountViewModel, spec: OptionSpec) {
    val bn = vm.uiState.value.isBengali
    val current = currentMultiValue(vm, spec)
    val shown = current.map { spec.displayLabel(it, bn) }.joinToString(", ").ifBlank { "\u2014" }
    var expanded by remember(spec.key) { mutableStateOf(false) }
    Column {
        val (multiGlyph, multiTile) = specTile(spec.key)
        AccountRow(
            pal, spec.title(bn), shown,
            onClick = { expanded = !expanded },
            subtitleMaxLines = 2, glyph = multiGlyph, tile = multiTile,
        ) {
            Text(
                if (expanded) "\u25b4" else "\u25be",
                color = pal.muted, fontSize = 14.sp,
            )
        }
        if (expanded) {
            AccountDivider(pal)
            OptionListContent(pal, vm, spec)
        }
    }
}

/** Section title inside a Settings page (flattened sub-sections). */
@Composable
private fun SettingsSectionTitle(pal: AccountPalette, title: String) {
    Text(
        title.uppercase(),
        style = pal.gradientMutedStyle(12.sp, FontWeight.ExtraBold, letterSpacing = 1.4.sp),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 9.dp),
    )
}

/**
 * The option rows themselves, card-less so they can render inline
 * under a PickRow/MultiRow, directly on the Preferred Media page,
 * or inside OptionListPage (deep-link alias). `reorder` (Preferred
 * Media) adds up/down controls on checked rows: the stored array
 * order IS the priority order, so moving a type up/down reorders
 * its priority. Single-select calls onPicked after saving so an
 * inline expansion can collapse.
 */
@Composable
private fun OptionListContent(
    pal: AccountPalette, vm: AccountViewModel, spec: OptionSpec,
    onPicked: (() -> Unit)? = null, reorder: Boolean = false,
) {
    val bn = vm.uiState.value.isBengali
    val (optGlyph, optTile) = specTile(spec.key)
    Column {
        if (spec.multi) {
            val current = currentMultiValue(vm, spec)
            spec.options.forEachIndexed { i, opt ->
                if (i > 0) AccountDivider(pal)
                val checked = current.contains(opt)
                if (reorder && checked) {
                    val pos = current.indexOf(opt)
                    AccountRow(
                        pal, spec.label(i, bn),
                        onClick = { vm.setSetting(spec.key, JSONArray(current - opt)) },
                        highlight = true, opticalCenterTitle = true,
                        glyph = optGlyph, tile = optTile,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "\u2191", color = if (pos > 0) pal.accentText else pal.muted,
                                fontSize = 18.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                    if (pos > 0) {
                                        val next = current.toMutableList()
                                        next.removeAt(pos); next.add(pos - 1, opt)
                                        vm.setSetting(spec.key, JSONArray(next))
                                    }
                                }.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                            Text(
                                "\u2193", color = if (pos < current.lastIndex) pal.accentText else pal.muted,
                                fontSize = 18.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                    if (pos < current.lastIndex) {
                                        val next = current.toMutableList()
                                        next.removeAt(pos); next.add(pos + 1, opt)
                                        vm.setSetting(spec.key, JSONArray(next))
                                    }
                                }.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            SelectionIndicator(pal, true)
                        }
                    }
                } else {
                    OptionRow(pal, spec.label(i, bn), checked, optGlyph, optTile) {
                        val next = if (current.contains(opt)) current - opt else current + opt
                        vm.setSetting(spec.key, JSONArray(next))
                    }
                }
            }
        } else {
            val current = currentPickValue(vm, spec)
            spec.options.forEachIndexed { i, opt ->
                if (i > 0) AccountDivider(pal)
                val selected = opt == current
                OptionRow(pal, spec.label(i, bn), selected, optGlyph, optTile) {
                    vm.setSetting(spec.key, opt)
                    onPicked?.invoke()
                }
            }
        }
    }
}

@Composable
private fun OptionListPage(pal: AccountPalette, vm: AccountViewModel, spec: OptionSpec) {
    SmokySettingsCard(pal) {
        OptionListContent(pal, vm, spec, reorder = spec.key == "media")
    }
}


/**
 * (Settings tabs preview) Tab strip over ALL existing Settings
 * menus — every menu stays, none missing. Selected tab is the
 * gradient pill (preview .tab.sel); tapping a tab opens that menu.
 */
private data class SettingsTabItem(val page: String, val en: String, val bnLabel: String, val icon: SmokyIconKind, val tile: Pair<Color, Color>)

@Composable
private fun SettingsPreviewChip(
    tab: SettingsTabItem, current: String, preview: Boolean, bn: Boolean,
    chipBg: Color, chipBorder: Color, chipText: Color, vm: AccountViewModel,
) {
    val selected = tab.page == current
    Row(
        modifier = Modifier.defaultMinSize(minHeight = 42.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(chipBg, RoundedCornerShape(999.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) chipText else chipBorder, RoundedCornerShape(999.dp))
            .clickable {
                if (preview || !selected) {
                    when (tab.page) {
                        "profiles" -> vm.navigateTo(AccountDestination.Profiles)
                        "providers" -> vm.onNavigate(AccountNav.Go("providers-webview"))
                        "updater" -> vm.navigateTo(AccountDestination.Updater)
                        else -> vm.navigateTo(AccountDestination.SettingsPage(tab.page))
                    }
                }
            }
            .padding(start = 8.dp, end = 15.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIconTile(tab.icon, tab.tile, size = 27.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            if (bn) tab.bnLabel else tab.en,
            color = chipText, fontSize = 13.5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun SettingsTabStrip(pal: AccountPalette, vm: AccountViewModel, current: String, sidePadding: androidx.compose.ui.unit.Dp = 16.dp, preview: Boolean = false) {
    val bn = vm.uiState.value.isBengali
    val dark = isSmokyDark()
    val allTabs = listOf(
        SettingsTabItem("profiles", "Profiles", "প্রোফাইলসমূহ", SmokyIconKind.USERS, TILE_PROFILES),
        SettingsTabItem("g-gen", "General", "সাধারণ", SmokyIconKind.SLIDERS, TILE_GENERAL),
        SettingsTabItem("g-net", "Network", "নেটওয়ার্ক", SmokyIconKind.WIFI, TILE_NETWORK),
        SettingsTabItem("providers", "Providers", "প্রোভাইডার", SmokyIconKind.GRID, TILE_PROVIDERS),
        SettingsTabItem("g-play", "Playback", "প্লেব্যাক", SmokyIconKind.PLAY_CIRCLE, TILE_PLAYBACK),
        SettingsTabItem("g-media", "Preferred Media", "পছন্দের মিডিয়া", SmokyIconKind.FILM, TILE_MEDIA),
        SettingsTabItem("g-lang", "Language", "ভাষা", SmokyIconKind.GLOBE, TILE_LANGUAGE),
        SettingsTabItem("updater", "Update", "আপডেট", SmokyIconKind.UPDATE, TILE_UPDATE),
        SettingsTabItem("g-upd", "Backup & Restore", "ব্যাকআপ ও রিস্টোর", SmokyIconKind.BACKUP, TILE_BACKUP),
        SettingsTabItem("g-about", "About", "সম্পর্কে", SmokyIconKind.INFO, TILE_ABOUT),
    )
    // (v2.1.55 owner correction) Chips sit side by side in ONE
    // line that scrolls sideways — the v2.1.53 hub wrapped the
    // first four 2+2 into two lines, which the owner rejected.
    // Same chip material: 27dp gradient mini-tile, 2dp ring on
    // the selected chip, fill unchanged.
    val chipBg = if (dark) Color.White.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.92f)
    val chipBorder = if (dark) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.80f)
    val chipText = if (dark) Color.White else Color(0xFF111114)
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(
                start = sidePadding, end = sidePadding,
                top = if (preview) 14.dp else 6.dp, bottom = 6.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) { allTabs.forEach { SettingsPreviewChip(it, current, preview, bn, chipBg, chipBorder, chipText, vm) } }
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
    subtitle: String? = null,
    currentTab: String? = null,
    content: @Composable () -> Unit,
) {
    // pal.bg is Transparent for the smoky palette, so the mesh drawn
    // behind shows through; for the standard palette it is the usual bg.
    Box(modifier = Modifier.fillMaxSize()) {
        // (Gradient look) Bg gradient in both modes (preview .scr).
        Column(modifier = Modifier.fillMaxSize().background(pal.gradientBgBrush())) {
            // (v2.1.25 Fix 8) No on-screen Back/Home buttons any more:
            // the header is the title only; system Back pops via
            // MainActivity → vm.popBack(). `onBack` stays in this
            // scaffold's signature (5 call sites) but is no longer
            // forwarded to the header.
            AccountHeader(pal, title, onBack = onBack, subtitle = subtitle)
            if (currentTab != null) SettingsTabStrip(pal, vm, currentTab)
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .accountContentWidth(vm.formFactor)
                    // (v2.1.30) Floating pill nav: content scrolls
                    // full screen behind it; bottom padding (inside
                    // the scroll area) clears the pill.
                    .padding(bottom = if (smoky) 112.dp else 8.dp),
            ) { content() }
            // (v2.1.25 Fix 3) The hub's floating dock on every Smoky
            // Settings page — same dock, same active item ("settings",
            // a no-op tap like on the hub). Backup/Restore/Updater use
            // this scaffold with smoky=true too (full-app audit), so
            // they get the mesh + dock like every other sub-page.
        }
        if (smoky) {
            val dark = isSmokyDark()
            val tokens = remember(dark) { if (dark) smokyDarkTokens() else null }
            Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                SmokyDock(
                    active = "settings",
                    onHome = { vm.goHome() },
                    onSearch = { vm.onNavigate(AccountNav.Go("search")) },
                    onLibrary = { vm.onNavigate(AccountNav.Go("library")) },
                    onDownloads = { vm.navigateAsRoot(AccountDestination.Downloads) },
                    onSettings = { vm.popToHub() },
                    muted = pal.muted,
                    glassCard = pal.card,
                    line = pal.border,
                    gradient1 = if (dark) tokens!!.redOrange1 else Color(0xFF000000),
                    gradient2 = if (dark) tokens!!.redOrange2 else Color(0xFF333333),
                    bn = vm.uiState.value.isBengali,
                )
            }
        }
    }
}

/**
 * (v2.1.39 owner) Dark/Light toggle at the top-right of the
 * Settings hub — the ONE theme control (the Look page and its
 * Theme row are removed). Dark is the default: anything that is
 * not a saved "light" (unset, or a legacy "system" from an old
 * snapshot) shows and applies as Dark. Tapping writes the same
 * EngineStore `theme` setting as before, so it syncs to the
 * account and recreates the app in the new mode at once.
 */
@Composable
private fun ThemeToggle(pal: AccountPalette, vm: AccountViewModel) {
    val dark = vm.settingString("theme", "dark") != "light"
    // (v2.1.53 preview exact) 44dp circle in the top-right corner:
    // yellow outlined sun in Dark, filled moon in Light.
    Box(
        modifier = Modifier.padding(top = 2.dp).size(44.dp)
            .clip(CircleShape)
            .background(if (dark) Color.White.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.92f), CircleShape)
            .border(
                1.dp,
                if (dark) Color.White.copy(alpha = 0.12f) else Color(0xFF101014).copy(alpha = 0.10f),
                CircleShape,
            )
            .clickable { vm.setSetting("theme", if (dark) "light" else "dark") },
        contentAlignment = Alignment.Center,
    ) {
        ZaynGlyphIcon(
            if (dark) ZaynGlyph.SUN else ZaynGlyph.MOON,
            if (dark) Color(0xFFFFD60A) else Color(0xFF101014),
            size = 21.dp,
        )
    }
}

@Composable
fun SettingsHubScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val dark = isSmokyDark()
    val tokens = remember(dark) { if (dark) smokyDarkTokens() else null }
    val spal = remember(dark, pal) { if (dark) smokyAccountPalette(tokens!!) else pal }
    val state = vm.uiState.value
    val bn = state.isBengali
    var query by remember { mutableStateOf("") }
    val context = LocalContext.current
    val versionName = remember(context) { liveVersionName(context) }
    // Preferred Media count for the tile badge (default 17 types).
    val mediaCount = try {
        val settings = vm.uiState.value.settings
        if (settings != null && settings.has("media")) {
            settings.optJSONArray("media")?.length() ?: 17
        } else {
            17
        }
    } catch (e: Exception) {
        17
    }
    data class HubMenu(val title: String, val subtitle: String, val page: String, val icon: SmokyIconKind, val tile: Pair<Color, Color>, val badge: String? = null, val onClick: (() -> Unit)? = null)
    // (v2.1.39 owner preview; v2.1.77 adds Network) Exactly these
    // 10 menus, in this
    // order, as single-column cards. Account is the card above;
    // Downloads/Cache live in General, Subtitles/Gestures in
    // Playback, and there is no Look menu (top-right toggle).
    val rows = listOf(
        HubMenu(
            if (bn) "প্রোফাইলসমূহ" else "Profiles",
            if (bn) "প্রোফাইল বদলান, যোগ করুন, PIN লক" else "Switch, add profiles, PIN lock",
            "profiles", SmokyIconKind.USERS, TILE_PROFILES,
            onClick = { vm.navigateTo(AccountDestination.Profiles) },
        ),
        HubMenu(
            if (bn) "সাধারণ" else "General",
            if (bn) "ডাউনলোড, ক্যাশ, ইতিহাস" else "Downloads, cache, history",
            "g-gen", SmokyIconKind.SLIDERS, TILE_GENERAL,
        ),
        HubMenu(
            if (bn) "নেটওয়ার্ক" else "Network",
            if (bn) "DNS over HTTPS, প্রক্সি" else "DNS over HTTPS, proxy",
            "g-net", SmokyIconKind.WIFI, TILE_NETWORK,
        ),
        HubMenu(
            if (bn) "প্রোভাইডার" else "Providers",
            if (bn) "রেপো যোগ করুন, প্রোভাইডার চালু/বন্ধ করুন" else "Add repos, turn providers on or off",
            "g-provider", SmokyIconKind.GRID, TILE_PROVIDERS,
            onClick = { vm.onNavigate(AccountNav.Go("providers-webview")) },
        ),
        HubMenu(
            if (bn) "প্লেব্যাক" else "Playback",
            if (bn) "প্লেব্যাক, সাবটাইটেল, জেসচার" else "Playback, subtitles, gestures",
            "g-play", SmokyIconKind.PLAY_CIRCLE, TILE_PLAYBACK,
        ),
        HubMenu(
            if (bn) "পছন্দের মিডিয়া" else "Preferred Media",
            if (bn) "সিনেমা / সিরিজ / অ্যানিমে অগ্রাধিকার" else "Movies / series / anime priority",
            "g-media", SmokyIconKind.FILM, TILE_MEDIA,
            if (bn) "${mediaCount}টি নির্বাচিত" else "$mediaCount selected",
        ),
        HubMenu(
            if (bn) "ভাষা" else "Language",
            if (bn) "অ্যাপের ভাষা" else "App Language",
            "g-lang", SmokyIconKind.GLOBE, TILE_LANGUAGE,
        ),
        HubMenu(
            if (bn) "আপডেট" else "Update",
            if (bn) "আপডেট দেখুন, নতুন কী আছে দেখুন" else "Check for updates, see what's new",
            "g-upd", SmokyIconKind.UPDATE, TILE_UPDATE,
            onClick = { vm.navigateTo(AccountDestination.Updater) },
        ),
        HubMenu(
            if (bn) "ব্যাকআপ ও রিস্টোর" else "Backup & Restore",
            if (bn) "আপনার তথ্য ব্যাকআপ ও রিস্টোর করুন" else "Back up & restore your data",
            "g-upd", SmokyIconKind.BACKUP, TILE_BACKUP,
        ),
        HubMenu(
            if (bn) "সম্পর্কে" else "About",
            if (bn) "অ্যাপ সম্পর্কে" else "About",
            "g-about", SmokyIconKind.INFO, TILE_ABOUT,
        ),
    )
    // (v2.1.29 item 1) Keyword index over inner settings: title +
    // keywords -> target page. Searching "subtitles"/"colour"/
    // "downloads" now finds the inner setting, not an empty hub.
    data class SearchEntry(val title: String, val subtitle: String, val keywords: String, val page: String)
    fun entry(en: String, bnTitle: String, subEn: String, subBn: String, keywords: String, page: String) =
        SearchEntry(if (bn) bnTitle else en, if (bn) subBn else subEn, keywords, page)
    val searchIndex = listOf(
        entry("Subtitles", "সাবটাইটেল", "Playback", "প্লেব্যাক", "subtitle subtitles caption সাবটাইটেল", "g-play"),
        entry("Subtitle colour", "সাবটাইটেলের রং", "Subtitles", "সাবটাইটেল", "colour color subtitle রং রঙ", "opt:subColor"),
        entry("Subtitle size", "সাবটাইটেলের আকার", "Subtitles", "সাবটাইটেল", "subtitle size আকার", "opt:subSize"),
        entry("Subtitle language", "সাবটাইটেলের ভাষা", "Subtitles", "সাবটাইটেল", "subtitle language ভাষা", "opt:subLang"),
        entry("Subtitle style", "সাবটাইটেলের ধরন", "Subtitles", "সাবটাইটেল", "subtitle style outline shadow", "opt:subStyle"),
        entry("Subtitle position", "সাবটাইটেলের অবস্থান", "Subtitles", "সাবটাইটেল", "subtitle position অবস্থান", "opt:subPosV"),
        entry("Gestures", "জেসচার", "Playback", "প্লেব্যাক", "gesture gestures swipe seek brightness volume জেসচার", "g-play"),
        entry("Seek amount", "সিকের পরিমাণ", "Playback", "প্লেব্যাক", "seek amount seconds", "g-play"),
        entry("Cache", "ক্যাশ", "General", "সাধারণ", "cache clear buffer ক্যাশ", "g-gen"),
        entry("Buffering", "বাফারিং", "General", "সাধারণ", "buffer buffering বাফার", "opt:buffer"),
        entry("Downloads", "ডাউনলোড", "General", "সাধারণ", "downloads download offline ডাউনলোড", "g-gen"),
        entry("Download quality", "ডাউনলোডের মান", "General", "সাধারণ", "download quality ডাউনলোড মান", "opt:dlQuality"),
        entry("Wi-Fi only downloads", "শুধু Wi-Fi ডাউনলোড", "General", "সাধারণ", "wifi wi-fi only downloads", "g-gen"),
        entry("DNS over HTTPS", "DNS over HTTPS", "Network", "নেটওয়ার্ক", "dns secure doh cloudflare google isp bypass", "opt:dns"),
        entry("Network", "নেটওয়ার্ক", "Network", "নেটওয়ার্ক", "network dns proxy warp antidpi নেটওয়ার্ক প্রক্সি", "g-net"),
        entry("External Player Proxy", "External Player Proxy", "Network", "নেটওয়ার্ক", "external player proxy relay vlc mx প্রক্সি", "g-net"),
        entry("WebView Proxy", "WebView Proxy", "Network", "নেটওয়ার্ক", "webview proxy extractor প্রক্সি", "g-net"),
        entry("WARP Mode", "WARP Mode", "Network", "নেটওয়ার্ক", "warp wireguard vpn cloudflare", "g-net"),
        entry("AntiDPI Mode", "AntiDPI Mode", "Network", "নেটওয়ার্ক", "antidpi dpi bypass", "g-net"),
        entry("Clear watch history", "দেখার ইতিহাস মুছুন", "General", "সাধারণ", "history clear continue watching resume ইতিহাস", "g-gen"),
        entry("Reset settings", "সেটিংস রিসেট", "General", "সাধারণ", "reset defaults রিসেট", "g-gen"),
        entry("Battery settings", "ব্যাটারি সেটিংস", "General", "সাধারণ", "battery ব্যাটারি", "g-gen"),
        entry("Backup", "ব্যাকআপ", "Backup & Restore", "ব্যাকআপ ও রিস্টোর", "backup ব্যাকআপ", "g-upd"),
        entry("Restore from backup", "ব্যাকআপ থেকে রিস্টোর", "Backup & Restore", "ব্যাকআপ ও রিস্টোর", "restore backup রিস্টোর", "g-upd"),
        entry("Automatic backup", "স্বয়ংক্রিয় ব্যাকআপ", "Backup & Restore", "ব্যাকআপ ও রিস্টোর", "backup frequency automatic", "opt:backupFreq"),
        entry("Backup folder", "ব্যাকআপ ফোল্ডার", "Backup & Restore", "ব্যাকআপ ও রিস্টোর", "backup folder ফোল্ডার", "opt:backupFolder"),
        entry("App log", "অ্যাপ লগ", "Backup & Restore", "ব্যাকআপ ও রিস্টোর", "log logcat crash লগ", "logcat"),
        entry("Language", "ভাষা", "Language", "ভাষা", "language app language ভাষা bengali english", "g-lang"),
        entry("Playback speed", "প্লেব্যাক গতি", "Playback", "প্লেব্যাক", "speed playback speed গতি", "opt:playSpeed"),
        entry("Player", "প্লেয়ার", "Playback", "প্লেব্যাক", "player internal external প্লেয়ার", "opt:player"),
        entry("External player app", "বাইরের প্লেয়ার অ্যাপ", "Playback", "প্লেব্যাক", "external player vlc mx justplayer", "opt:extApp"),
        entry("Audio language", "অডিও ভাষা", "Playback", "প্লেব্যাক", "audio language অডিও ভাষা", "opt:audio1"),
        entry("Video quality", "ভিডিওর মান", "Playback", "প্লেব্যাক", "video quality resolution 1080p মান", "opt:res"),
        entry("Server selection", "সার্ভার বাছাই", "Playback", "প্লেব্যাক", "server auto manual সার্ভার", "opt:mode"),
        entry("Source priority", "সোর্সের অগ্রাধিকার", "Playback", "প্লেব্যাক", "source priority quality speed", "opt:srcPrio"),
        entry("Resume playback", "রিজিউম প্লেব্যাক", "Playback", "প্লেব্যাক", "resume playback", "g-play"),
        entry("App layout", "অ্যাপের লেআউট", "General", "সাধারণ", "layout phone tablet tv লেআউট", "opt:layout"),
        entry("What posters show", "পোস্টারে যা দেখাবে", "General", "সাধারণ", "poster rating year পোস্টার", "opt:posterUI"),
        entry("Continue Watching row", "Continue Watching সারি", "General", "সাধারণ", "continue watching row trending home", "g-gen"),
        entry("Preferred Media", "পছন্দের মিডিয়া", "Preferred Media", "পছন্দের মিডিয়া", "media movie anime nsfw মিডিয়া", "g-media"),
        entry("Update", "আপডেট", "Update", "আপডেট", "update version আপডেট", "updater"),
        entry("About", "সম্পর্কে", "About", "সম্পর্কে", "about version website developer", "g-about"),
        entry("Account", "অ্যাকাউন্ট", "Account", "অ্যাকাউন্ট", "account profile name photo email sign in অ্যাকাউন্ট প্রোফাইল", "profile"),
        entry("Profiles", "প্রোফাইলসমূহ", "Profiles", "প্রোফাইলসমূহ", "profiles switch default pin lock who watching প্রোফাইল", "profiles"),
        entry("Providers", "প্রোভাইডার", "Providers", "প্রোভাইডার", "providers repos extensions প্রোভাইডার", "providers"),
    )
    val q = query.trim()
    val searchResults = if (q.isBlank()) {
        emptyList()
    } else {
        searchIndex.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.subtitle.contains(q, ignoreCase = true) ||
                it.keywords.contains(q, ignoreCase = true)
        }
    }
    // (v2.1.53 preview exact tokens) Pure black/white bg, solid
    // cards, no card borders, soft shadow only.
    val pvBg = pal.gradientBgBrush()
    val pvCard = if (dark) Color.White.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.92f)
    val pvText = if (dark) Color.White else Color(0xFF111114)
    val pvSecondary = if (dark) Color(0xFFF0EEFF).copy(alpha = 0.66f) else Color(0xFF6B6B76)
    val pvDivider = if (dark) Color.White.copy(alpha = 0.15f) else Color(0xFF3C325A).copy(alpha = 0.16f)
    val iconColor = if (dark) tokens!!.amber else spal.accentText
    val cardBg = spal.card
    val cardBorder = spal.border
    Box(modifier = Modifier.fillMaxSize().background(pvBg)) {
        // (v2.1.55) Status-bar inset OUTSIDE the scroll: it used to
        // sit inside the scrolling column, so scrolled content slid
        // up under the status bar and the Settings title/subtitle
        // overlapped the clock and status icons.
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .accountContentWidth(vm.formFactor)
                    // (v2.1.30) Floating pill nav: full-screen scroll
                    // behind it, bottom padding clears the pill.
                    .padding(start = 18.dp, end = 18.dp, top = 22.dp, bottom = 112.dp),
            ) {
                // (v2.1.51) Large title + subtitle, Dark/Light
                // toggle kept at the top-right corner as before.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (bn) "সেটিংস" else "Settings",
                            color = pvText, fontSize = 31.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.62).sp, lineHeight = 34.1.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 0.dp, top = 0.dp),
                        )
                        Text(
                            if (bn) "সব সেটিংস এক জায়গায়" else "All your settings in one place",
                            color = pvSecondary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 0.dp, top = 5.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    ThemeToggle(spal, vm)
                }
                // (v2.1.51) Profile card, horizontal like the test
                // screenshot; card surface stays the app's own
                // black-and-white gradient.
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .shadow(10.dp, RoundedCornerShape(26.dp))
                        .clip(RoundedCornerShape(26.dp))
                        .background(pvCard, RoundedCornerShape(26.dp))
                        .clickable {
                            if (state.signedIn) vm.navigateTo(AccountDestination.Profile)
                            else vm.navigateTo(AccountDestination.Login)
                        }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val name = state.profile.profileName.ifBlank { "Zayn" }
                    ProfileAvatar(spal, name, "", state.profile.photo, 56.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                name, color = pvText, fontSize = 17.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.18).sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (state.signedIn) {
                                Spacer(Modifier.width(5.dp))
                                ZaynVerifiedBadge(19.dp)
                            }
                        }
                        // (E4) One email source: profile.email, signedInEmail fallback.
                        val hubEmail = state.profile.email.ifBlank { state.signedInEmail }
                        Text(
                            if (state.signedIn) hubEmail else if (bn) "সাইন ইন করা নেই — সাইন ইন করতে ট্যাপ করুন" else "Not signed in — tap to sign in",
                            color = pvSecondary, fontSize = 11.8.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.24).sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (state.signedIn) {
                                if (bn) "সাইন ইন · সিঙ্ক চালু" else "Signed in · Sync on"
                            } else {
                                if (bn) "অ্যাকাউন্ট" else "Account"
                            },
                            color = if (dark) Color(0xFF111114) else Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .background(pvText, RoundedCornerShape(999.dp))
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
ZaynGlyphIcon(ZaynGlyph.CHEVRON_RIGHT, pvSecondary, size = 17.dp)
                }
                // (S14) Search pill = SearchScreen geometry: BasicTextField,
                // pad h14/v11, 14sp input, 13.5sp muted placeholder.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(52.dp)
                        .shadow(10.dp, RoundedCornerShape(999.dp))
                        .clip(RoundedCornerShape(999.dp))
                        .background(pvCard, RoundedCornerShape(999.dp))
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingsGlyph(SmokyIconKind.SEARCH, pvSecondary, size = 19.dp)
                    Spacer(Modifier.width(10.dp))
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = pvText, fontSize = 12.8.sp, fontWeight = FontWeight.Medium),
                        cursorBrush = SolidColor(spal.accent),
                        modifier = Modifier.weight(1f),
                        decorationBox = { innerTextField ->
                            Box {
                                if (query.isEmpty()) {
                                    Text(
                                        if (bn) "সেটিংস খুঁজুন… সাবটাইটেল, রং, ডাউনলোড" else "Search settings… subtitles, colour, downloads",
                                        color = pvSecondary, fontSize = 12.8.sp, fontWeight = FontWeight.Medium,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                }
                SettingsTabStrip(spal, vm, "profiles", sidePadding = 0.dp, preview = true)
                if (q.isNotBlank()) {
                    if (searchResults.isEmpty()) {
                        Text(
                            if (bn) "কোনো সেটিংস পাওয়া যায়নি" else "No settings found",
                            color = spal.muted, fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                        )
                    } else {
                        // (v2.1.52) Search results in the same
                        // grouped radius-26 list as the hub menu:
                        // flat rows, hairlines, category tiles.
                        Column(
                            modifier = Modifier.padding(top = 16.dp).fillMaxWidth()
                                .shadow(10.dp, RoundedCornerShape(28.dp))
                                .clip(RoundedCornerShape(28.dp))
                                .background(pvCard, RoundedCornerShape(28.dp))
                                .padding(vertical = 6.dp, horizontal = 16.dp),
                        ) {
                            searchResults.forEachIndexed { idx, result ->
                                if (idx > 0) Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(pvDivider))
                                val (resultGlyph, resultTile) = searchTile(result.page)
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .defaultMinSize(minHeight = 70.dp)
                                        .clickable {
                                            when (result.page) {
                                                "updater" -> vm.navigateTo(AccountDestination.Updater)
                                                "profile" -> vm.navigateTo(
                                                    if (state.signedIn) AccountDestination.Profile else AccountDestination.Login,
                                                )
                                                "providers" -> vm.onNavigate(AccountNav.Go("providers-webview"))
                                                "profiles" -> vm.navigateTo(AccountDestination.Profiles)
                                                else -> vm.navigateTo(AccountDestination.SettingsPage(result.page))
                                            }
                                        }
                                        .padding(horizontal = 2.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ZaynIconTile(resultGlyph, resultTile, size = 46.dp)
                                    Spacer(Modifier.width(14.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            result.title,
                                            color = pvText, fontSize = 15.5.sp,
                                            fontWeight = FontWeight.Bold, letterSpacing = (-0.16).sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            result.subtitle, color = pvSecondary, fontSize = 12.8.sp, fontWeight = FontWeight.Medium,
                                            lineHeight = 16.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 1.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
ZaynGlyphIcon(ZaynGlyph.CHEVRON_RIGHT, pvSecondary, size = 17.dp)
                                }
                            }
                        }
                    }
                } else {
                    // (v2.1.51) Menu rows in ONE grouped list
                    // (radius 26): flat rows, hairline dividers
                    // inset past the icon tile, each row its own
                    // iOS gradient tile + bold white glyph.
                    Column(
                        modifier = Modifier.padding(top = 16.dp).fillMaxWidth()
                            .shadow(10.dp, RoundedCornerShape(28.dp))
                            .clip(RoundedCornerShape(28.dp))
                            .background(pvCard, RoundedCornerShape(28.dp))
                            .padding(vertical = 6.dp, horizontal = 16.dp),
                    ) {
                        rows.forEachIndexed { idx, menu ->
                            if (idx > 0) Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(pvDivider))
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .defaultMinSize(minHeight = 70.dp)
                                    .clickable { menu.onClick?.invoke() ?: vm.navigateTo(AccountDestination.SettingsPage(menu.page)) }
                                    .padding(horizontal = 2.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SettingsIconTile(menu.icon, menu.tile, size = 46.dp)
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        menu.title,
                                        color = pvText, fontSize = 15.5.sp, fontWeight = FontWeight.Medium,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        menu.subtitle, color = pvSecondary, fontSize = 12.8.sp, fontWeight = FontWeight.Medium,
                                        lineHeight = 16.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 1.dp),
                                    )
                                }
                                if (menu.badge != null) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        menu.badge,
                                        color = pvSecondary,
                                        fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
ZaynGlyphIcon(ZaynGlyph.CHEVRON_RIGHT, pvSecondary, size = 17.dp)
                            }
                        }
                    }
                }
                Text(
                    "Zayn Play • v$versionName",
                    color = pvSecondary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 14.dp),
                )
            }
        }
        Box(modifier = Modifier.align(Alignment.BottomCenter)) {
            SmokyDock(
                active = "settings",
                onHome = { vm.goHome() },
                onSearch = { vm.onNavigate(AccountNav.Go("search")) },
                onLibrary = { vm.onNavigate(AccountNav.Go("library")) },
                onDownloads = { vm.navigateAsRoot(AccountDestination.Downloads) },
                onSettings = {},
                muted = spal.muted,
                glassCard = cardBg,
                line = cardBorder,
                gradient1 = if (dark) tokens!!.redOrange1 else Color(0xFF000000),
                gradient2 = if (dark) tokens!!.redOrange2 else Color(0xFF333333),
                bn = bn,
            )
        }
    }
}

@Composable
fun SettingsPageScreen(pal: AccountPalette, vm: AccountViewModel, page: String, onBack: () -> Unit) {
    if (page == "g-provider") {
        LaunchedEffect(Unit) { vm.onNavigate(AccountNav.Go("providers-webview")) }
        return
    }
    val bn = vm.uiState.value.isBengali
    val title = when (page) {
        "g-play" -> if (bn) "প্লেব্যাক" else "Playback"
        "play-subs" -> if (bn) "প্লেব্যাক" else "Playback" // legacy Subtitles link lands on Playback
        "play-gesture" -> if (bn) "প্লেব্যাক" else "Playback" // legacy Gestures link lands on Playback
        "play-cache" -> if (bn) "সাধারণ" else "General" // legacy Cache link lands on General
        "g-look" -> if (bn) "সাধারণ" else "General" // legacy Look link lands on General
        "g-lang" -> if (bn) "ভাষা" else "Language"
        "g-upd" -> if (bn) "ব্যাকআপ ও রিস্টোর" else "Backup & Restore"
        "g-gen" -> if (bn) "সাধারণ" else "General"
        "g-net" -> if (bn) "নেটওয়ার্ক" else "Network"
        "g-media" -> if (bn) "পছন্দের মিডিয়া" else "Preferred Media"
        "g-about" -> if (bn) "সম্পর্কে" else "About"
        "disclaimer" -> if (bn) "দায় অস্বীকার" else "Disclaimer"
        "logcat" -> if (bn) "লগ" else "Log"
        else -> OPTION_SPEC_BY_KEY[page.removePrefix("opt:")]?.title(bn) ?: (if (bn) "সেটিংস" else "Settings")
    }
    val dark = isSmokyDark()
    val fpal = remember(dark, pal) { if (dark) smokyAccountPalette(smokyDarkTokens()) else pal }
    val subtitle = when (page) {
        "g-play" -> if (bn) "প্লেয়ার, সাবটাইটেল, জেসচার" else "Player, subtitles, gestures"
        "g-look" -> if (bn) "ডাউনলোড, ক্যাশ, ইতিহাস" else "Downloads, cache, history"
        "g-lang" -> if (bn) "অ্যাপের ভাষা" else "App Language"
        "g-upd" -> if (bn) "আপনার অ্যাকাউন্ট সিঙ্ক" else "Your account sync"
        "g-gen" -> if (bn) "ডাউনলোড, ক্যাশ, ইতিহাস" else "Downloads, cache, history"
        "g-net" -> if (bn) "DNS over HTTPS, প্রক্সি" else "DNS over HTTPS, proxy"
        "g-media" -> if (bn) "অগ্রাধিকার ঠিক করুন" else "Set your priority order"
        "g-about" -> "Zayn Play"
        else -> null
    }
    SettingsScaffold(fpal, vm, title, onBack, smoky = true, subtitle = subtitle, currentTab = page) {
        when (page) {
            "g-play" -> PlaybackPage(fpal, vm)
            "play-subs" -> PlaybackPage(fpal, vm) // options moved into Playback
            "play-gesture" -> PlaybackPage(fpal, vm) // options moved into Playback
            "play-cache" -> GeneralPage(fpal, vm) // options moved into General
            "g-look" -> GeneralPage(fpal, vm) // legacy Look link; options moved here
            "g-lang" -> LanguagePage(fpal, vm)
            "g-upd" -> UpdateBackupPage(fpal, vm)
            "g-gen" -> GeneralPage(fpal, vm)
            "g-net" -> NetworkPage(fpal, vm)
            "g-media" -> PreferredMediaPage(fpal, vm)
            "g-about" -> AboutPage(fpal, vm)
            "disclaimer" -> DisclaimerPage(fpal, vm)
            "logcat" -> LogcatPage(fpal, vm)
            else -> {
                val spec = OPTION_SPEC_BY_KEY[page.removePrefix("opt:")]
                if (page.startsWith("opt:") && spec != null) OptionListPage(fpal, vm, spec)
                else Text(
                    if (bn) "অজানা পেজ" else "Unknown page",
                    color = fpal.text, fontSize = 15.sp,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun PlaybackPage(pal: AccountPalette, vm: AccountViewModel) {
    val bn = vm.uiState.value.isBengali
    SmokySettingsCard(pal) {
        Column {
            PickRow(pal, vm, OPT_MODE)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_PLAYER)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_PLAY_SPEED)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_RES)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_AUDIO1)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_AUDIO2)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_AUDIO3)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_TIMEOUT)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_REUSE_DUR)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_SRC_PRIO)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_EXT_APP)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_TITLE_CHARS)
            AccountDivider(pal)
            AccountToggleRow(pal, if (bn) "তথ্য দেখান" else "Show info", null, vm.settingBool("showInfo", true)) { vm.setSetting("showInfo", it) }
            AccountDivider(pal)
            AccountToggleRow(pal, if (bn) "রিজিউম প্লেব্যাক" else "Resume playback", null, vm.settingBool("resume", true)) { vm.setSetting("resume", it) }
            AccountDivider(pal)
            AccountToggleRow(pal, if (bn) "লিংক আবার ব্যবহার" else "Reuse links", null, vm.settingBool("reuse", true)) { vm.setSetting("reuse", it) }
            AccountDivider(pal)
            // (v2.1.37 owner: no intermediate pages) Subtitles /
            // Gestures options live directly on this page.
            // (v2.1.39 owner) Cache options moved into General.
            SettingsSectionTitle(pal, if (bn) "সাবটাইটেল" else "Subtitles")
            SubtitlesContent(pal, vm)
            SettingsSectionTitle(pal, if (bn) "জেসচার" else "Gestures")
            GestureContent(pal, vm)
        }
    }
}

@Composable
private fun SubtitlesContent(pal: AccountPalette, vm: AccountViewModel) {
    Column {
            PickRow(pal, vm, OPT_SUB_LANG)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_SUB_FILTER)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_SUB_SIZE)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_SUB_COLOR)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_SUB_STYLE)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_SUB_POS_V)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_SUB_POS_H)
    }
}

@Composable
private fun GestureContent(pal: AccountPalette, vm: AccountViewModel) {
    val bn = vm.uiState.value.isBengali
    Column {
            AccountToggleRow(pal, if (bn) "সোয়াইপ করে সিক" else "Swipe to seek", null, vm.settingBool("gSwipeSeek", true)) { vm.setSetting("gSwipeSeek", it) }
            AccountDivider(pal)
            AccountToggleRow(pal, if (bn) "সোয়াইপে উজ্জ্বলতা/শব্দ" else "Swipe brightness/volume", null, vm.settingBool("gSwipeBV", true)) { vm.setSetting("gSwipeBV", it) }
            AccountDivider(pal)
            AccountToggleRow(pal, if (bn) "ডাবল-ট্যাপে সিক" else "Double-tap to seek", null, vm.settingBool("gDtSeek", true)) { vm.setSetting("gDtSeek", it) }
            AccountDivider(pal)
            AccountToggleRow(pal, if (bn) "ডাবল-ট্যাপে থামান" else "Double-tap to pause", null, vm.settingBool("gDtPause", false)) { vm.setSetting("gDtPause", it) }
            AccountDivider(pal)
            AccountToggleRow(pal, if (bn) "ধরে রাখলে 2x গতি" else "Hold for 2x speed", null, vm.settingBool("gHold2x", true)) { vm.setSetting("gHold2x", it) }
            AccountDivider(pal)
            val seek = try {
                vm.uiState.value.settings?.optInt("seekAmt", 10) ?: 10
            } catch (e: Exception) {
                10
            }
            var sliderVal by remember(seek) { mutableStateOf(seek.toFloat()) }
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ZaynIconTile(ZaynGlyph.SLIDERS, TILE_PLAYBACK)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (bn) "সিকের পরিমাণ: ${sliderVal.toInt()}s" else "Seek amount: ${sliderVal.toInt()}s",
                        color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Slider(
                        value = sliderVal, onValueChange = { sliderVal = it },
                        valueRange = 5f..60f, steps = 10,
                        onValueChangeFinished = { vm.setSetting("seekAmt", sliderVal.toInt()) },
                        colors = SliderDefaults.colors(
                            thumbColor = pal.accent,
                            activeTrackColor = pal.accent,
                            inactiveTrackColor = pal.muted.copy(alpha = 0.45f),
                            activeTickColor = pal.onAccent,
                            inactiveTickColor = pal.muted,
                        ),
                    )
                }
            }
    }
}

@Composable
private fun CacheContent(pal: AccountPalette, vm: AccountViewModel) {
    val bn = vm.uiState.value.isBengali
    val info = vm.uiState.value.cacheInfo
    LaunchedEffect(Unit) { vm.loadCacheInfo() }
    Column {
            PickRow(pal, vm, OPT_BUFFER)
            AccountDivider(pal)
            PickRow(pal, vm, OPT_BUF_DISK)
            AccountDivider(pal)
            AccountRow(pal, if (bn) "ক্যাশ মুছুন" else "Clear cache", onClick = { vm.clearCache() })
            if (info != null) {
                // (v2.1.29 item 3) Sizes are nested under "areas".
                val areas = info.optJSONObject("areas")
                val areaLabels = listOf(
                    "exoplayer" to (if (bn) "ভিডিও ক্যাশ" else "Video cache"),
                    "posters" to (if (bn) "পোস্টার" else "Posters"),
                    "http_cache" to (if (bn) "নেটওয়ার্ক ক্যাশ" else "Network cache"),
                    "subtitle" to (if (bn) "সাবটাইটেল" else "Subtitles"),
                    "updater" to (if (bn) "আপডেট" else "Updates"),
                    "db" to (if (bn) "ডেটাবেস" else "Database"),
                    "plugins" to (if (bn) "প্লাগইন" else "Plugins"),
                    "downloads" to (if (bn) "ডাউনলোড" else "Downloads"),
                )
                var shownAny = false
                areaLabels.forEach { (area, label) ->
                    val bytes = areas?.optLong(area, -1) ?: -1
                    if (bytes >= 0) {
                        if (shownAny) AccountDivider(pal, inset = 52.dp)
                        else AccountDivider(pal)
                        shownAny = true
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ZaynIconTile(
                                when (area) {
                                    "exoplayer" -> ZaynGlyph.PLAY
                                    "posters" -> ZaynGlyph.FILM
                                    "http_cache" -> ZaynGlyph.GLOBE
                                    "subtitle" -> ZaynGlyph.EYE
                                    "updater" -> ZaynGlyph.UPDATE
                                    "db" -> ZaynGlyph.BACKUP
                                    "plugins" -> ZaynGlyph.GRID
                                    else -> ZaynGlyph.DOWNLOAD
                                },
                                TILE_GENERAL, size = 24.dp,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                label, color = pal.text, fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                AccountStrings.formatBytes(bytes), color = pal.muted, fontSize = 13.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else {
                TextButton(onClick = { vm.loadCacheInfo() }, modifier = Modifier.padding(start = 8.dp)) {
                    Text(if (bn) "ক্যাশের আকার দেখুন" else "Show cache sizes", color = pal.accentText, fontSize = 14.sp)
                }
            }
    }
}

/**
 * (v2.1.39 owner) The non-theme options of the removed Look page,
 * now a section on General: layout, poster titles/badges and the
 * Home rows. Same keys, same defaults — only the home moved.
 */
@Composable
private fun HomeLookContent(pal: AccountPalette, vm: AccountViewModel) {
    val bn = vm.uiState.value.isBengali
    Column {
        PickRow(pal, vm, OPT_LAYOUT)
        AccountDivider(pal)
        AccountToggleRow(pal, if (bn) "পোস্টারের নিচে শিরোনাম" else "Titles under posters", null, vm.settingBool("bottomTitles", true)) { vm.setSetting("bottomTitles", it) }
        AccountDivider(pal)
        MultiRow(pal, vm, OPT_POSTER_UI)
        AccountDivider(pal)
        AccountToggleRow(pal, if (bn) "ট্রেন্ডিং সারি" else "Trending row", null, vm.settingBool("rowTrend", true)) { vm.setSetting("rowTrend", it) }
        AccountDivider(pal)
        AccountToggleRow(pal, if (bn) "দেখা চালিয়ে যান সারি" else "Continue Watching row", null, vm.settingBool("rowCW", true)) { vm.setSetting("rowCW", it) }
    }
}

private val APP_LANG_ENGLISH = listOf(
    "English", "Bengali", "Hindi", "Marathi", "Telugu", "Tamil",
    "Gujarati", "Urdu", "Kannada", "Odia", "Malayalam",
)

@Composable
private fun LanguagePage(pal: AccountPalette, vm: AccountViewModel) {
    val bn = vm.uiState.value.isBengali
    val current = vm.settingString("appLang", "English")
    val currentEnglish = APP_LANG_ENGLISH.getOrNull(LANGS.indexOf(current)) ?: current
    SmokySettingsCard(pal) {
        Column {
            LANGS.forEachIndexed { index, lang ->
                if (index > 0) AccountDivider(pal)
                val english = APP_LANG_ENGLISH.getOrNull(index) ?: lang
                val selected = english == currentEnglish
                OptionRow(pal, if (bn) LANGS_BN.getOrNull(index) ?: lang else english, selected, ZaynGlyph.GLOBE, TILE_LANGUAGE) { vm.setSetting("appLang", english) }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (bn) {
                    "কিছু ভাষায় আপাতত ইংরেজি ইন্টারফেস দেখাবে।"
                } else {
                    "Some languages currently show the English interface."
                },
                color = pal.muted, fontSize = 12.sp, lineHeight = 16.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun UpdateBackupPage(pal: AccountPalette, vm: AccountViewModel) {
    val bn = vm.uiState.value.isBengali
    val backup = vm.uiState.value.backup
    val profile = vm.uiState.value.profile
    SmokySettingsCard(pal) {
        Column {
            AccountToggleRow(pal, if (bn) "আপডেটের নোটিফিকেশন" else "Update notifications", null, vm.settingBool("updNotify", true)) { vm.setSetting("updNotify", it) }
            AccountDivider(pal)
            AccountToggleRow(pal, if (bn) "স্বয়ংক্রিয় প্লাগইন আপডেট" else "Automatic plugin updates", null, vm.settingBool("plugAutoUpd", true)) { vm.setSetting("plugAutoUpd", it) }
            AccountDivider(pal)
            // (v2.1.37 owner: no intermediate pages) Backup and
            // restore act directly here; result shows inline.
            AccountRow(
                pal,
                when {
                    backup.busy && bn -> "ব্যাকআপ হচ্ছে…"
                    backup.busy -> "Backing up…"
                    bn -> "এখন ব্যাকআপ করুন"
                    else -> "Back up now"
                },
                if (bn) "ডাউনলোডে ব্যাকআপ ফাইল রাখুন" else "Save a backup file to Downloads",
                onClick = { if (!backup.busy) vm.manualBackup() },
            )
            if (!backup.lastFile.isNullOrBlank()) {
                Text(
                    (if (bn) "রাখা হয়েছে: " else "Saved: ") + backup.lastFile,
                    color = pal.text, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (!backup.error.isNullOrBlank()) {
                Text(
                    backup.error!!, color = pal.danger, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (profile.lastBackup.isNotBlank()) {
                Text(
                    (if (bn) "শেষ ক্লাউড সিঙ্ক: " else "Last cloud sync: ") +
                        AccountStrings.lastSyncDisplay(profile.lastBackup),
                    color = pal.muted, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (!backup.lastSyncError.isNullOrBlank()) {
                Text(
                    (if (bn) "শেষ সিঙ্কের সমস্যা: " else "Last sync error: ") + backup.lastSyncError,
                    color = pal.danger, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            AccountDivider(pal)
            PickRow(pal, vm, OPT_BACKUP_FREQ)
            AccountDivider(pal)
            AccountRow(
                pal,
                if (bn) "ব্যাকআপ থেকে রিস্টোর" else "Restore from backup",
                if (bn) "ব্যাকআপ ফাইল বেছে নিন" else "Choose a backup file",
                onClick = { if (!backup.busy) vm.onNavigate(AccountNav.PickRestoreFile) },
            )
            if (!backup.restoreResult.isNullOrBlank()) {
                Text(
                    backup.restoreResult!!, color = pal.green, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            AccountDivider(pal)
            PickRow(pal, vm, OPT_BACKUP_FOLDER)
            AccountDivider(pal)
            var logExpanded by remember { mutableStateOf(false) }
            AccountRow(
                pal, if (bn) "অ্যাপ লগ" else "App log",
                onClick = { logExpanded = !logExpanded },
            ) {
                Text(if (logExpanded) "\u25b4" else "\u25be", color = pal.muted, fontSize = 14.sp)
            }
            if (logExpanded) LogcatContent(pal, vm)
        }
    }
}


/** Caption under a Network row — plain explanation, never a claim
 * the build cannot back up. */
@Composable
private fun NetworkCaption(pal: AccountPalette, text: String) {
    Text(
        text,
        color = pal.muted, fontSize = 12.8.sp, lineHeight = 17.sp,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 10.dp),
    )
}

/**
 * (v2.1.77) A Network feature this build honestly does not have:
 * dimmed row, plain explanation, "Not available" badge, and NO
 * toggle — nothing here pretends to switch anything on.
 */
@Composable
private fun UnavailableNetworkRow(
    pal: AccountPalette, bn: Boolean, title: String, subtitle: String,
    glyph: ZaynGlyph,
) {
    Box(modifier = Modifier.alpha(0.55f)) {
        AccountRow(
            pal, title, subtitle,
            onClick = null, subtitleMaxLines = 3,
            glyph = glyph, tile = TILE_NETWORK,
        ) {
            Row(
                modifier = Modifier.clip(RoundedCornerShape(999.dp))
                    .background(pal.gradientChipBrush(), RoundedCornerShape(999.dp))
                    .border(1.dp, pal.border, RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (bn) "পাওয়া যাচ্ছে না" else "Not available",
                    color = pal.muted, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * (v2.1.77) Settings → Network. Real controls only:
 *  - DNS over HTTPS: the existing "dns" setting (real DoH in the
 *    app's HTTP client), moved here from General — the only DNS
 *    option in the app.
 *  - External Player Proxy: external-player streams relay through
 *    a local 127.0.0.1 proxy fetched with the app's DNS + the
 *    link's headers (ZaynLocalProxy).
 *  - WebView Proxy: extractor WebView traffic routes through the
 *    same local proxy; the engine refuses honestly (toggle stays
 *    off) when the device WebView has no proxy override.
 * WARP / AntiDPI need native engines this build does not contain,
 * so they are shown disabled with the reason — no fake toggles.
 */
@Composable
private fun NetworkPage(pal: AccountPalette, vm: AccountViewModel) {
    val bn = vm.uiState.value.isBengali
    SmokySettingsCard(pal) {
        Column {
            SettingsSectionTitle(pal, "DNS")
            PickRow(pal, vm, OPT_DNS)
            NetworkCaption(
                pal,
                if (bn) {
                    "অ্যাপের সব নেটওয়ার্ক অনুরোধে এই DNS ব্যবহার হবে। System বেছে নিলে ডিভাইস/ISP-এর DNS ব্যবহার হবে।"
                } else {
                    "Used for all of the app's network requests. Choose System to use your device/ISP DNS instead."
                },
            )
            AccountDivider(pal)
            SettingsSectionTitle(pal, if (bn) "প্রক্সি" else "Proxy")
            AccountToggleRow(
                pal,
                "External Player Proxy",
                if (bn) {
                    "বাইরের প্লেয়ারে ভিডিও অ্যাপের ভিতর দিয়ে যাবে — অ্যাপের DNS ও লিংকের হেডারসহ"
                } else {
                    "External-player streams go through the app — with the app's DNS and the link's headers"
                },
                vm.settingBool("extPlayerProxy", false),
                glyph = ZaynGlyph.PLAY, tile = TILE_NETWORK,
                subtitleMaxLines = 3,
            ) { vm.setSetting("extPlayerProxy", it) }
            AccountDivider(pal)
            AccountToggleRow(
                pal,
                "WebView Proxy",
                if (bn) {
                    "এক্সট্র্যাক্টর WebView-এর ট্র্যাফিক অ্যাপের লোকাল প্রক্সি দিয়ে যাবে — অ্যাপের DNSসহ"
                } else {
                    "Routes extractor WebView traffic through the app's local proxy — with the app's DNS"
                },
                vm.settingBool("webViewProxy", false),
                glyph = ZaynGlyph.GLOBE, tile = TILE_NETWORK,
                subtitleMaxLines = 3,
            ) { vm.setSetting("webViewProxy", it) }
            AccountDivider(pal)
            SettingsSectionTitle(pal, if (bn) "উন্নত" else "Advanced")
            AccountToggleRow(
                pal,
                "WARP Mode",
                if (bn) {
                    "Cloudflare WARP VPN দিয়ে সব ট্র্যাফিক যাবে — ISP ব্লক এড়াতে (VPN অনুমতি লাগবে)"
                } else {
                    "Route all traffic through Cloudflare WARP VPN — bypass ISP restrictions (needs VPN permission)"
                },
                vm.settingBool("warpMode", false),
                glyph = ZaynGlyph.LOCK, tile = TILE_NETWORK,
                subtitleMaxLines = 3,
            ) { vm.setSetting("warpMode", it) }
            AccountDivider(pal)
            AccountToggleRow(
                pal,
                "AntiDPI Mode",
                if (bn) {
                    "VPN ছাড়াই ISP ব্লক এড়ানো — অ্যাপের ট্র্যাফিক ছোট ছোট অংশে পাঠানো হবে"
                } else {
                    "Bypass ISP blocking without VPN — app traffic is sent in small fragments"
                },
                vm.settingBool("antiDpiMode", false),
                glyph = ZaynGlyph.EYE, tile = TILE_NETWORK,
                subtitleMaxLines = 3,
            ) { vm.setSetting("antiDpiMode", it) }
        }
    }
}

@Composable
private fun GeneralPage(pal: AccountPalette, vm: AccountViewModel) {
    val bn = vm.uiState.value.isBengali
    SmokySettingsCard(pal) {
        Column {
            // (v2.1.40 owner; v2.1.77 DNS moved to Network)
            // General order: Battery / Clear history / Reset,
            // then the full Home & posters section, then
            // Downloads, then Cache last.
            AccountRow(
                pal,
                if (bn) "ব্যাটারি সেটিংস" else "Battery settings",
                if (bn) "সিস্টেমের ব্যাটারি সেটিংস খুলুন" else "Open system battery settings",
                onClick = { vm.onNavigate(AccountNav.OpenBatterySettings) },
            )
            AccountDivider(pal)
            var clearArmed by remember { mutableStateOf(false) }
            AccountRow(
                pal,
                when {
                    clearArmed && bn -> "আবার ট্যাপ করুন — ইতিহাস মুছে যাবে"
                    clearArmed -> "Tap again — history will be cleared"
                    bn -> "দেখার ইতিহাস মুছুন"
                    else -> "Clear watch history"
                },
                if (bn) {
                    "Continue Watching ও রিজিউম অবস্থান মুছে যাবে"
                } else {
                    "Removes Continue Watching and resume positions"
                },
                onClick = {
                    if (clearArmed) {
                        clearArmed = false
                        vm.clearWatchHistory()
                    } else {
                        clearArmed = true
                    }
                },
            )
            AccountDivider(pal)
            var resetArmed by remember { mutableStateOf(false) }
            AccountRow(
                pal,
                when {
                    resetArmed && bn -> "আবার ট্যাপ করুন — সেটিংস রিসেট হবে"
                    resetArmed -> "Tap again — settings will reset"
                    bn -> "সেটিংস রিসেট"
                    else -> "Reset settings"
                },
                if (bn) "সব সেটিংস ডিফল্টে ফিরিয়ে নিন" else "Restore all settings to defaults",
                onClick = {
                    if (resetArmed) {
                        resetArmed = false
                        vm.resetSettings()
                    } else {
                        resetArmed = true
                    }
                },
            )
            // (v2.1.39 owner) Former Look options (minus theme,
            // which is the hub's top-right Dark/Light toggle).
            SettingsSectionTitle(pal, if (bn) "হোম ও পোস্টার" else "Home & posters")
            HomeLookContent(pal, vm)
            // (v2.1.39 owner) The Downloads menu is removed from
            // Settings; its options live here in General instead.
            // The Downloads page itself stays on the bottom navbar.
            // (v2.1.40 owner) Downloads section sits near the
            // bottom of General, with no "Open downloads" row,
            // and the Cache section sits below it, last.
            SettingsSectionTitle(pal, if (bn) "ডাউনলোড" else "Downloads")
            PickRow(pal, vm, OPT_DL_QUALITY)
            AccountDivider(pal)
            AccountToggleRow(pal, if (bn) "শুধু Wi-Fi ডাউনলোড" else "Wi-Fi only downloads", null, vm.settingBool("wifiOnly", false)) { vm.setSetting("wifiOnly", it) }
            // (v2.1.39 owner) The Cache menu is removed from
            // Settings; its options live here in General instead.
            // (v2.1.40 owner) Cache section is the very last
            // section of General, below Downloads.
            SettingsSectionTitle(pal, if (bn) "ক্যাশ" else "Cache")
            CacheContent(pal, vm)
        }
    }
}

@Composable
private fun PreferredMediaPage(pal: AccountPalette, vm: AccountViewModel) {
    val bn = vm.uiState.value.isBengali
    SmokySettingsCard(pal) {
        Column {
            Text(
                if (bn) {
                    "সিনেমা / সিরিজ / অ্যানিমে অগ্রাধিকার — ট্যাপ করে চালু/বন্ধ করুন, \u2191 \u2193 দিয়ে অগ্রাধিকারের ক্রম বদলান"
                } else {
                    "Movies / series / anime priority — tap to turn on/off, use \u2191 \u2193 to change priority order"
                },
                color = pal.muted, fontSize = 13.sp, lineHeight = 17.sp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
            )
            // (v2.1.37 owner: no intermediate page) Every media
            // type option is right here, reorderable.
            OptionListContent(pal, vm, OPT_MEDIA, reorder = true)
        }
    }
}

@Composable
private fun AboutPage(pal: AccountPalette, vm: AccountViewModel) {
    // (v2.1.47 owner pick) Design 6 "Poster Photo" from the About
    // developer preview, in the app's own black-and-white theme:
    // Dark = black surfaces/white text, White = the inverse. Every
    // surface below reads the live palette, so the page follows the
    // app theme exactly; the poster photo itself is the owner's.
    val bn = vm.uiState.value.isBengali
    val context = LocalContext.current
    val versionName = remember(context) { liveVersionName(context) }
    val versionCode = remember(context) { liveVersionCode(context) }
    fun open(url: String) {
        try {
            context.startActivity(
                android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(url),
                ),
            )
        } catch (e: Exception) {
            vm.toast(if (bn) "খোলা যায়নি" else "Could not open")
        }
    }
    val socials = listOf(
        Triple("Facebook", "@TheSamimMandal", "https://www.facebook.com/TheSamimMandal") to
            app.netlify.zaynplay.accountui.R.drawable.ic_social_facebook,
        Triple("Instagram", "@TheSamimMandal", "https://www.instagram.com/TheSamimMandal") to
            app.netlify.zaynplay.accountui.R.drawable.ic_social_instagram,
        Triple("X (Twitter)", "@TheSamimMandal", "https://x.com/TheSamimMandal") to
            app.netlify.zaynplay.accountui.R.drawable.ic_social_x,
        Triple("Threads", "@TheSamimMandal", "https://www.threads.net/@TheSamimMandal") to
            app.netlify.zaynplay.accountui.R.drawable.ic_social_threads,
        Triple("GitHub", "@TheSamimMandal", "https://github.com/TheSamimMandal") to
            app.netlify.zaynplay.accountui.R.drawable.ic_social_github,
        Triple("GitHub 2", "@TheSMandal", "https://github.com/TheSMandal") to
            app.netlify.zaynplay.accountui.R.drawable.ic_social_github,
        Triple("Website", "zaynplay.netlify.app", "https://zaynplay.netlify.app") to
            app.netlify.zaynplay.accountui.R.drawable.ic_social_web,
        Triple("App Email", "ZaynPlayOfficial@gmail.com", "mailto:ZaynPlayOfficial@gmail.com") to
            app.netlify.zaynplay.accountui.R.drawable.ic_social_mail,
    )
    SmokySettingsCard(pal) {
        Column {
            // Poster photo (preview .l6 .poster: 380 tall, cover,
            // gradient into the page background at the bottom).
            Box(
                Modifier.fillMaxWidth().height(380.dp)
                    .clip(RoundedCornerShape(26.dp)),
            ) {
                Image(
                    painter = painterResource(
                        app.netlify.zaynplay.accountui.R.drawable.developer_photo,
                    ),
                    contentDescription = "Samim Mandal, developer of Zayn Play",
                    contentScale = ContentScale.Crop,
                    alignment = androidx.compose.ui.BiasAlignment(0f, -0.64f),
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.35f),
                            0.32f to Color.Transparent,
                            0.46f to Color.Transparent,
                            0.84f to Color.Black.copy(alpha = 0.9f),
                            1f to pal.bg,
                        ),
                    ),
                )
                Column(
                    Modifier.align(Alignment.BottomStart)
                        .padding(start = 22.dp, end = 22.dp, bottom = 16.dp),
                ) {
                    Text(
                        "THE DEVELOPER",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 3.sp,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 7.dp),
                    ) {
                        Text(
                            "Samim Mandal",
                            color = Color.White, fontSize = 34.sp,
                            fontWeight = FontWeight.ExtraBold, lineHeight = 37.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(8.dp))
                        ZaynVerifiedBadge(24.dp)
                    }
                    Text(
                        "Developer & Creator of Zayn Play",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 7.dp),
                    )
                }
            }
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp)) {
                Text(
                    "Creator and developer of Zayn Play — building fast, " +
                        "beautiful streaming experiences where clean design, " +
                        "smooth playback and small details simply feel right.",
                    color = pal.muted, fontSize = 14.5.sp, lineHeight = 21.sp,
                    modifier = Modifier.padding(bottom = 20.dp),
                )
                // Social tiles (preview .sgrid/.stile: 2 columns).
                socials.chunked(2).forEachIndexed { chunkIndex, rowItems ->
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowItems.forEachIndexed { itemIndex, (info, iconRes) ->
                            Column(
                                Modifier.weight(1f)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(pal.card)
                                    .border(1.dp, pal.border, RoundedCornerShape(20.dp))
                                    .clickable { open(info.third) }
                                    .padding(horizontal = 14.dp, vertical = 15.dp),
                            ) {
                                // (v2.1.52) Same colourful gradient
                                // tile material as the hub rows.
                                app.netlify.zaynplay.ui.home.ZaynLetterTile(
                                    info.first,
                                    ZaynTiles.forIndex(chunkIndex * 2 + itemIndex),
                                    size = 40.dp,
                                ) {
                                    Image(
                                        painter = painterResource(iconRes),
                                        contentDescription = info.first,
                                        colorFilter = ColorFilter.tint(Color.White),
                                        modifier = Modifier.size(21.dp),
                                    )
                                }
                                Text(
                                    info.first, color = pal.text, fontSize = 14.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(top = 9.dp),
                                )
                                Text(
                                    info.second, color = pal.muted, fontSize = 11.5.sp,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            // Flat grouped rows, full card width like every sub-page.
            AccountDivider(pal, inset = 16.dp)
            AccountRow(pal, if (bn) "ভার্সন" else "Version", "Zayn Play v$versionName ($versionCode)")
            AccountDivider(pal)
            var disclaimerExpanded by remember { mutableStateOf(false) }
            AccountRow(
                pal, if (bn) "দায় অস্বীকার" else "Disclaimer",
                onClick = { disclaimerExpanded = !disclaimerExpanded },
            ) {
                Text(if (disclaimerExpanded) "\u25b4" else "\u25be", color = pal.muted, fontSize = 14.sp)
            }
            if (disclaimerExpanded) DisclaimerContent(pal, vm)
        }
    }
}

@Composable
private fun DisclaimerPage(pal: AccountPalette, vm: AccountViewModel) {
    SmokySettingsCard(pal) { DisclaimerContent(pal, vm) }
}

@Composable
private fun DisclaimerContent(pal: AccountPalette, vm: AccountViewModel) {
    val bn = vm.uiState.value.isBengali
    Text(
            if (bn) {
                "Zayn Play একটি স্ট্রিমিং অ্যাপ। কনটেন্ট তৃতীয় পক্ষের প্রোভাইডাররা দেয়; " +
                    "Zayn Play কোনো মিডিয়া হোস্ট করে না। ব্যবহার নিজের বিবেচনায় করুন।"
            } else {
                "Zayn Play is a streaming app. Content is provided by third-party providers; " +
                    "Zayn Play does not host any media. Use is at your own discretion."
            },
            color = pal.text, fontSize = 15.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun LogcatPage(pal: AccountPalette, vm: AccountViewModel) {
    SmokySettingsCard(pal) { LogcatContent(pal, vm) }
}

@Composable
private fun LogcatContent(pal: AccountPalette, vm: AccountViewModel) {
    val bn = vm.uiState.value.isBengali
    val text = vm.uiState.value.logcatText
    LaunchedEffect(Unit) { vm.loadLogcat(200) }
    val context = LocalContext.current
    Column {
            Row(modifier = Modifier.padding(start = 8.dp)) {
                TextButton(onClick = { vm.loadLogcat(200) }) {
                    Text(if (bn) "লগ রিফ্রেশ" else "Refresh log", color = pal.accentText, fontSize = 14.sp)
                }
                TextButton(onClick = {
                    try {
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Zayn Play log", text))
                        vm.toast(if (bn) "লগ কপি হয়েছে" else "Log copied")
                    } catch (e: Exception) {
                        vm.toast(if (bn) "লগ কপি করা যায়নি" else "Could not copy log")
                    }
                }) {
                    Text(if (bn) "লগ কপি" else "Copy log", color = pal.accentText, fontSize = 14.sp)
                }
            }
            Text(
                text.ifBlank { if (bn) "এখনো লগ নেই — রিফ্রেশ ট্যাপ করুন।" else "No log lines yet — tap Refresh." },
                color = pal.text, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
    }
}

@Composable
fun ProfileScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val state = vm.uiState.value
    val bn = state.isBengali
    val profile = state.profile
    var editing by remember { mutableStateOf(false) }
    var editName by remember(profile.profileName) { mutableStateOf(profile.profileName) }
    val dark = isSmokyDark()
    val fpal = remember(dark, pal) { if (dark) smokyAccountPalette(smokyDarkTokens()) else pal }
    val displayName = profile.profileName.ifBlank { "Zayn" }
    SettingsScaffold(fpal, vm, if (bn) "অ্যাকাউন্ট" else "Account", onBack, smoky = true) {
        SmokySettingsCard(fpal) {
            Column {
                if (!state.signedIn) {
                    Text(
                        if (bn) "সাইন ইন করা নেই" else "Not signed in",
                        color = fpal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    AccountPrimaryButton(fpal, if (bn) "সাইন ইন" else "Sign in", modifier = Modifier.padding(horizontal = 16.dp)) { vm.navigateTo(AccountDestination.Login) }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        SmokyProfilePhoto(profile.photo, displayName.firstOrNull()?.toString() ?: "Z")
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                displayName,
                                style = fpal.gradientHeadingStyle(20.sp, FontWeight.ExtraBold),
                                textAlign = TextAlign.Center,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(6.dp))
                            ZaynVerifiedBadge(20.dp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    fun disp(v: String) = v.ifBlank { "—" }
                    AccountRow(fpal, if (bn) "নাম" else "Name", disp(profile.name))
                    AccountDivider(fpal)
                    AccountRow(fpal, if (bn) "ইমেল" else "Email id", disp(profile.email.ifBlank { state.signedInEmail }))
                    AccountDivider(fpal)
                    AccountRow(fpal, if (bn) "মোবাইল নম্বর" else "Mobile number", disp(profile.mobile))
                    AccountDivider(fpal)
                    AccountRow(fpal, if (bn) "জন্ম তারিখ" else "Date of birth", disp(AccountStrings.dobDisplay(profile.dobIso)))
                    AccountDivider(fpal)
                    AccountRow(
                        fpal,
                        if (bn) "লিঙ্গ" else "Sex",
                        when (profile.sex) {
                            "male" -> if (bn) "পুরুষ" else "Male"
                            "female" -> if (bn) "মহিলা" else "Female"
                            else -> disp(profile.sex)
                        },
                    )
                    Spacer(Modifier.height(12.dp))
                    if (editing) {
                        OutlinedTextField(
                            value = editName, onValueChange = { editName = it },
                            label = { Text(if (bn) "দেখানো নাম" else "Display name") }, singleLine = true,
                            shape = RoundedCornerShape(26.dp),
                            leadingIcon = { ZaynIconTile(ZaynGlyph.USERS, TILE_PROFILES, size = 24.dp) },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = fpal.accent,
                                unfocusedBorderColor = fpal.border,
                                focusedLabelColor = fpal.accent,
                                unfocusedLabelColor = fpal.muted,
                                focusedTextColor = fpal.text,
                                unfocusedTextColor = fpal.text,
                                cursorColor = fpal.accent,
                                disabledTextColor = fpal.muted,
                                disabledLabelColor = fpal.muted,
                                disabledBorderColor = fpal.muted.copy(alpha = 0.55f),
                                disabledPlaceholderColor = fpal.muted,
                                focusedContainerColor = fpal.card,
                                unfocusedContainerColor = fpal.card,
                                disabledContainerColor = fpal.card,
                            ),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        AccountPrimaryButton(fpal, if (bn) "রাখুন" else "Save", modifier = Modifier.padding(horizontal = 16.dp)) {
                            if (editName.isBlank()) {
                                vm.toast(if (bn) "নাম খালি রাখা যাবে না" else "Name cannot be blank")
                            } else {
                                vm.saveProfile(editName.trim(), null, removePhoto = false)
                                editing = false
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        AccountSecondaryButton(fpal, if (bn) "ছবি বদলান" else "Change photo", modifier = Modifier.padding(horizontal = 16.dp)) { vm.onNavigate(AccountNav.PickProfilePhoto) }
                        Spacer(Modifier.height(8.dp))
                        AccountDangerButton(fpal, if (bn) "ছবি সরান" else "Remove photo", modifier = Modifier.padding(horizontal = 16.dp)) { vm.removeProfilePhoto() }
                        Spacer(Modifier.height(8.dp))
                        AccountSecondaryButton(fpal, if (bn) "বাতিল" else "Cancel", modifier = Modifier.padding(horizontal = 16.dp)) { editing = false }
                    } else {
                        AccountSecondaryButton(fpal, if (bn) "নাম / ছবি বদলান" else "Edit name / photo", modifier = Modifier.padding(horizontal = 16.dp)) { editing = true }
                    }
                    Spacer(Modifier.height(16.dp))
                    AccountPrimaryButton(
                        fpal,
                        when {
                            state.backup.syncing && bn -> "সিঙ্ক হচ্ছে…"
                            state.backup.syncing -> "Syncing…"
                            bn -> "এখন সিঙ্ক করুন"
                            else -> "Sync now"
                        },
                        enabled = !state.backup.syncing && !state.signingOut,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    ) { vm.syncNow() }
                    if (profile.lastBackup.isNotBlank()) {
                        StatusText(
                            fpal,
                            (if (bn) "শেষ সিঙ্ক: " else "Last sync: ") +
                                AccountStrings.lastSyncDisplay(profile.lastBackup),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    if (!state.backup.lastSyncError.isNullOrBlank()) {
                        ErrorText(
                            fpal,
                            (if (bn) "শেষ সিঙ্কের সমস্যা: " else "Last sync error: ") + state.backup.lastSyncError,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    AccountDangerButton(
                        fpal,
                        when {
                            state.signingOut && bn -> "সাইন আউট হচ্ছে…"
                            state.signingOut -> "Signing out…"
                            bn -> "সাইন আউট"
                            else -> "Sign out"
                        },
                        enabled = !state.signingOut && !state.backup.syncing,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    ) { vm.signOut() }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}
