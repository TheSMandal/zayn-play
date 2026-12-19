package app.netlify.zaynplay.ui.browse

import app.netlify.zaynplay.ui.home.ZaynI18n

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.netlify.zaynplay.ui.home.CwEntry
import app.netlify.zaynplay.ui.home.HomeItem
import app.netlify.zaynplay.ui.home.HomeProvider
import app.netlify.zaynplay.ui.home.effectivePosterHeaders
import app.netlify.zaynplay.ui.home.BlankTitleSkeleton
import app.netlify.zaynplay.ui.home.PosterImage
import app.netlify.zaynplay.ui.home.limitTitleChars
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynGlyphIcon
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ProviderIcon
import app.netlify.zaynplay.ui.home.ZaynLetterTile
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (Phase 2 native Browse) Browse-local shared UI ONLY (audit §13.1).
 * Palette tokens are the hardcoded Home palette (Q3 decision) — the same
 * values HomeScreen.kt uses, copied so :browse-ui never reads primaryColor
 * at runtime. The content card mirrors Home's ContentCard (which is
 * private to HomeScreen.kt) with one addition: long-press support for the
 * §7.5 menu.
 */

data class BrowsePalette(
    val bg: Color,
    val panel: Color,
    val panel2: Color,
    val line: Color,
    val ink: Color,
    val ink2: Color,
    val cardBorder: Color,
    // (v2.1.23 Fix 7) Search-pill border: Home's lineStrong
    // (White .18 dark / 0xFFDDE1E8 light) — NOT the Browse tokens'
    // lineStrong (.16), which is unused and is not Home's value.
    // SearchScreen's pill uses this so its border matches Home's
    // SearchButton exactly, in both modes.
    val lineStrong: Color,
    // (v2.1.22) The preview's gradient pair: #ff2d20 -> #ff7a18 in
    // dark (Smoky), the existing red-orange in light.
    val gradient1: Color = Color(0xFFFFFFFF),
    val gradient2: Color = Color(0xFFB8B8B8),
    // (v2.1.30 B&W) Text/icon colour ON the gradient.
    val onGradient: Color = Color(0xFF0A0A0A),
)

// (v2.1.22) Dark is now the Smoky palette (see SmokyNoir.kt); the
// v2.1.21 dark values are superseded — the preview is dark-only and
// light mode keeps BrowseLightPalette unchanged below.
// (v2.6.8 grey theme) Flat mid tones of Dark #333333 -> #0A0A0A /
// Light #FFFFFF -> #E2E2E2; screen backgrounds use gradBgBrush.
val BrowseDarkPalette = BrowsePalette(
    bg = Color(0xFF1F1F1F),
    panel = Color(0xFF2E2E2E),
    panel2 = Color(0xFF383838),
    line = Color(0xFF4A4A4A),
    ink = Color(0xFFFFFFFF),
    ink2 = Color(0xFFB8B8B8),
    cardBorder = Color(0xFF4A4A4A),
    lineStrong = Color(0xFF4A4A4A),
    gradient1 = Color(0xFFFFFFFF),
    gradient2 = Color.White,
    onGradient = Color(0xFF0A0A0A),
)

val BrowseLightPalette = BrowsePalette(
    bg = Color(0xFFF2F2F2),
    panel = Color(0xFFFFFFFF),
    panel2 = Color(0xFFEDEDED),
    line = Color(0xFFCFCFCF),
    ink = Color(0xFF1A1A1A),
    ink2 = Color(0xFF555555),
    cardBorder = Color(0xFFCFCFCF),
    lineStrong = Color(0xFFCFCFCF),
    gradient1 = Color(0xFF262626),
    gradient2 = Color(0xFF262626),
    onGradient = Color(0xFFFFFFFF),
)

val BrowseAccent = Color(0xFFFFFFFF) // (v2.1.30 B&W) legacy accent; call sites use pal.ink
val BrowseGold = Color(0xFFA3A3A3) // (v2.1.25 full-app audit) Smoky star gold; was #E1B101. Currently unused (no call sites).

data class BrowseSizes(val sidePad: Dp, val cardW: Dp, val posterH: Dp, val columns: Int)

fun browseSizesFor(form: String): BrowseSizes = when (form) {
    "tablet" -> BrowseSizes(22.dp, 128.dp, 181.dp, 5)
    "tv" -> BrowseSizes(30.dp, 158.dp, 224.dp, 6)
    else -> BrowseSizes(14.dp, 112.dp, 158.dp, 3)
}

fun gridColumnsFor(form: String): Int = browseSizesFor(form).columns

/** (v2.1.23) Provider tile colours, per the approved preview
 * `provider-logo-under-poster-sample.html`: the four preview providers
 * keep their exact preview colours; any other provider gets a
 * deterministic colour from the same palette (hash of its name). */
private val PROVIDER_TILE_COLORS = listOf(Color(0xFF262626)) // (v2.1.30 B&W) monochrome provider tiles

fun providerTileColor(name: String): Color = Color(0xFF333333) // (v2.1.30 B&W) dark grey tile, white initial, both modes

/** (v2.1.23) Provider row under a poster: 24dp rounded tile with the
 * provider's first letter in white bold + the provider name in muted
 * 13sp. Search / Library / Downloads only — never Home (the provider
 * is already clear from Home's top tabs). */
@Composable
fun ProviderRow(
    name: String,
    muted: Color,
    modifier: Modifier = Modifier,
    iconUrl: String = "",
    pluginName: String = "",
) {
    Row(
        modifier = modifier.padding(top = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // (v2.1.67) Real provider icon + name. (v2.1.75) The
        // repo JSON iconUrl/pluginName now actually reach here —
        // name-only meant online-search-or-letter-tile, so e.g.
        // Castle TV showed "C" in Search while Home showed its
        // real icon.
        ProviderIcon(name = name, size = 24.dp, pluginName = pluginName, iconUrl = iconUrl)
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = name,
            color = muted,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Content card (button.card equivalent): poster + title (2-line clamp) + small line. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowseContentCard(
    pal: BrowsePalette,
    sizes: BrowseSizes,
    item: HomeItem,
    showTitle: Boolean,
    isTv: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    showProvider: Boolean = false,
    // (v2.1.27 Fix 6) "What posters show" + "Title max length"
    // (Settings → Look / Playback): year/rating lines and the title
    // cut follow the stored settings. Defaults keep every line and
    // cut nothing.
    showYear: Boolean = true,
    showRating: Boolean = true,
    titleMaxChars: Int = 0,
    // (v2.1.75) Live provider registry: resolves the real icon
    // for items parsed before the registry loaded (or from
    // library/CW rows with no stamped icon).
    providers: List<HomeProvider> = emptyList(),
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .width(sizes.cardW)
            .then(
                if (isTv) Modifier.border(
                    if (focused) 3.dp else 0.dp,
                    if (focused) Color.White else Color.Transparent,
                    RoundedCornerShape(13.dp),
                ) else Modifier,
            )
            .onFocusChanged { focused = it.isFocused }
            .focusable(enabled = isTv)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        PosterImage(
            url = item.poster,
            headers = item.effectivePosterHeaders(),
            contentDescription = item.title.ifBlank { "Poster" },
            modifier = Modifier
                .size(width = sizes.cardW, height = sizes.posterH)
                .clip(RoundedCornerShape(13.dp))
                .border(1.dp, pal.cardBorder, RoundedCornerShape(13.dp)),
            fallbackTitle = item.title,
            fallbackProvider = item.providerName,
        )
        if (showTitle) {
            Spacer(modifier = Modifier.height(6.dp))
            if (item.title.isBlank()) {
                BlankTitleSkeleton(
                    pal.ink2.copy(alpha = 0.28f),
                    Modifier.fillMaxWidth(0.82f).height(15.dp),
                )
            } else Text(
                text = limitTitleChars(item.title, titleMaxChars),
                color = pal.ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 15.sp,
            )
            val small = buildList {
                if (showYear && item.year.isNotBlank()) add(item.year)
                if (showRating && item.rating != null) add("★ %.1f".format(item.rating))
            }.joinToString("  •  ")
            if (small.isNotBlank()) {
                Text(text = small, color = pal.ink2, fontSize = 11.5.sp, maxLines = 1)
            }
        }
        if (showProvider && item.providerName.isNotBlank()) {
            val reg = providers.firstOrNull {
                (item.repoId.isBlank() || it.repoId == item.repoId) &&
                    (it.name == item.providerName || it.name == item.apiName ||
                        (it.pluginName.isNotBlank() && it.pluginName == item.providerName))
            }
            ProviderRow(
                name = item.providerName, muted = pal.ink2,
                iconUrl = item.providerIconUrl.ifBlank { reg?.iconUrl ?: "" },
                pluginName = item.providerPluginName.ifBlank { reg?.pluginName ?: "" },
            )
        }
    }
}

/** Grid shared by Search / List / Library (phone 3 / tablet 5 / TV 6 cols). */
@Composable
fun BrowseGrid(
    pal: BrowsePalette,
    sizes: BrowseSizes,
    items: List<HomeItem>,
    showTitle: Boolean,
    isTv: Boolean,
    gridState: LazyGridState,
    onOpen: (HomeItem) -> Unit,
    onLongPress: ((HomeItem) -> Unit)? = null,
    header: (@Composable () -> Unit)? = null,
    showProvider: Boolean = false,
    // (v2.1.27 Fix 6) "What posters show" + "Title max length" —
    // passed through to every card (defaults: show all, cut nothing).
    showYear: Boolean = true,
    showRating: Boolean = true,
    titleMaxChars: Int = 0,
    providers: List<HomeProvider> = emptyList(),
) {
    // (v2.6.5 perf) Dead poster-warm effect deleted (prefetch is a
    // no-op since v2.1.95; the warmKey joinToString still ran on
    // every recomposition). Cards load on demand as before.
    LazyVerticalGrid(
        columns = GridCells.Fixed(sizes.columns),
        state = gridState,
        contentPadding = PaddingValues(
            start = sizes.sidePad, end = sizes.sidePad,
            top = 8.dp, bottom = 112.dp, // (v2.1.30) clear the floating pill nav
        ),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (header != null) {
            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { header() }
        }
        items(items, key = { it.id }, contentType = { "poster" }) { item ->
            BrowseContentCard(
                pal = pal, sizes = sizes, item = item, showTitle = showTitle, isTv = isTv,
                onClick = { onOpen(item) },
                onLongClick = onLongPress?.let { { it(item) } },
                showProvider = showProvider,
                showYear = showYear,
                showRating = showRating,
                titleMaxChars = titleMaxChars,
                providers = providers,
            )
        }
    }
}

/** `.set-head` pattern: back chevron + title.
 * (v2.1.23) `statusBarsPadding()`: ListScreen puts this header first
 * in a full-size Column at y=0 under the edge-to-edge status bar, so
 * the bare 10px vertical padding put the chevron/title inside the
 * status-bar area. The 14/10px padding itself is unchanged. */
@Composable
fun BrowseHeader(pal: BrowsePalette, title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // (owner: bigger back/arrow everywhere) Same 52dp circle +
        // 26sp extra-bold arrow as the account/settings header
        // (was a ~39x35dp padded 24sp chevron).
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(gradChipBrush(pal))
                .border(1.dp, pal.line, androidx.compose.foundation.shape.CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "\u2190",
                color = pal.ink,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        ZaynIconTile(ZaynGlyph.GRID, ZaynTiles.forName(title))
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = title,
            style = gradHeadingStyle(pal, 20.sp, FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Bottom dock for Browse roots (Home / Search / Library). WebView dock is hidden with the WebView. */
/** (v2.1.22) The preview's floating 5-item dock (`.nav` +
 * `.n-float`): Feather icons + 11px labels, radius 999px, margins
 * 14/22/16px, glass card bg, 1px line border, active = white text on
 * the #ff2d20 -> #ff7a18 gradient pill. The v2.1.21 3-item text dock
 * is deleted — the preview has 5 items everywhere it shows a dock,
 * and Details now gets one too (Home active, per the preview).
 * Every item navigates. */
@Composable
fun BrowseDock(
    pal: BrowsePalette,
    current: String, // "home" | "search" | "library" | "downloads" | "settings" | ""
    onHome: () -> Unit,
    onSearch: () -> Unit,
    onLibrary: () -> Unit,
    onDownloads: () -> Unit,
    onSettings: () -> Unit,
) {
    val dark = isSystemInDarkTheme()
    SmokyBrowseDock(
        pal = pal,
        tokens = if (dark) smokyBrowseTokens() else null,
        current = current,
        onHome = onHome,
        onSearch = onSearch,
        onLibrary = onLibrary,
        onDownloads = onDownloads,
        onSettings = onSettings,
    )
}

/** Genre chip. (v2.1.29 Bug 39) Tappable when [onClick] is given
 * (Details wires it to a global genre search) — it looked tappable
 * but did nothing. C5 chip spec: radius 999, pad 15/9, 13.5sp
 * SemiBold, muted text. */
@Composable
fun GenreChip(pal: BrowsePalette, text: String, quality: Boolean = false, onClick: (() -> Unit)? = null) {
    // (v2.1.22) Preview `.dchip`: padding 8/15px, radius 999px,
    // border rgba(255,255,255,.2), bg rgba(255,255,255,.05),
    // 13.5px weight 600 — in dark mode. Light mode keeps the
    // v2.1.21 chip (panel2 bg, line border, 12px).
    val dark = isSystemInDarkTheme()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            // (v2.1.40 Design 1) Preview `.chip`: bg #1d1d22 /
            // border #2c2c33; quality chips `.chip.q` sit one
            // step lighter (#26262e / #3f3f48) — the card brush
            // is that step in the B&W gradient system.
            .background(if (quality) gradCardBrush(pal) else gradChipBrush(pal))
            .border(1.dp, pal.line, RoundedCornerShape(999.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (quality) {
                ZaynGlyphIcon(ZaynGlyph.EYE, ZaynTiles.media.first, size = 16.dp)
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(ZaynTiles.forName(text).first),
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = ZaynI18n.t(text), color = pal.ink,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

/** (v2.1.40 Episode Style A "Thumbnail List", preview
 * zayn-play-details-page-preview `.va .ep`) Episode row: 116x66
 * thumbnail (radius 11, play overlay, E-badge bottom-left) + title
 * "1. Name" 14 Bold + meta "S1 · E1 · 59m" 11.5 + 2-line synopsis
 * 12.5 + watched/progress + 38dp download circle. Real values only:
 * absent meta/synopsis parts hide, never invented. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EpisodeRowView(
    pal: BrowsePalette,
    ep: EpisodeRow,
    titlePoster: String,
    onClick: () -> Unit,
    // (v2.1.43) Title's provider poster headers for the episode
    // thumbnail (EpisodeRow itself carries none).
    posterHeaders: Map<String, String> = emptyMap(),
    // (v2.1.38) Per-episode download: live state + tap handler.
    // Null state = not downloaded; the button still shows.
    downloadState: EpisodeDownloadState? = null,
    bn: Boolean = false,
    onDownloadClick: (() -> Unit)? = null,
    // (v2.1.40 Style A) Selected = the episode Play targets;
    // watchFraction/watched come from real progress rows.
    selected: Boolean = false,
    watchFraction: Float? = null,
    watched: Boolean = false,
    // (v2.1.44) Long-press opens the Details options menu
    // (external player / download / library / watched).
    onLongClick: (() -> Unit)? = null,
    // (details speed) First visible rows load on the priority
    // lane instead of queueing behind rail posters.
    priority: Boolean = false,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .then(
                    if (selected) Modifier.background(gradCardBrush(pal))
                        .border(1.dp, pal.line, RoundedCornerShape(14.dp))
                    else Modifier,
                )
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(horizontal = 8.dp, vertical = 13.dp),
        ) {
            // Thumbnail (preview `.va .thumb`): 116x66, radius 11.
            Box(
                modifier = Modifier
                    .size(width = 116.dp, height = 66.dp)
                    .clip(RoundedCornerShape(11.dp)),
            ) {
                PosterImage(
                    url = ep.posterUrl.ifBlank { titlePoster },
                    targetMaxPx = 384,
                    priority = priority,
                    noFade = true,
                    headers = posterHeaders,
                    contentDescription = ep.name.ifBlank { "Episode" },
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.28f)),
                    contentAlignment = Alignment.Center,
                ) {
                    ZaynGlyphIcon(ZaynGlyph.PLAY, Color.White, size = 24.dp)
                }
                if (ep.episode != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 6.dp, bottom = 6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(ZaynTiles.playback.first, ZaynTiles.playback.second),
                                ),
                            )
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "E${ep.episode}", color = Color.White,
                            fontSize = 10.sp, fontWeight = FontWeight.ExtraBold,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Top) {
                    // Title (preview `.ep-title`): "1. Name", 14 Bold.
                    val cleanName = ep.name.trim()
                        .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                    Text(
                        text = when {
                            cleanName != null && ep.episode != null -> "${ep.episode}. $cleanName"
                            cleanName != null -> cleanName
                            else -> episodeLabel(ep)
                        },
                        color = pal.ink, fontSize = 14.sp,
                        fontWeight = FontWeight.Bold, lineHeight = 19.sp,
                        modifier = Modifier.weight(1f),
                    )
                    // (v2.1.38) Per-episode download button (preview
                    // `.dlbtn` 38dp circle): ⬇ download, % downloading
                    // (tap = pause), ⏳ waiting (tap = cancel),
                    // ▶ paused (tap = resume), ✓ done, ! failed.
                    if (onDownloadClick != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(
                                    if (downloadState?.status == "done") {
                                        Brush.linearGradient(
                                            listOf(ZaynTiles.update.first, ZaynTiles.update.second),
                                        )
                                    } else {
                                        gradChipBrush(pal)
                                    },
                                )
                                .border(1.dp, pal.line, CircleShape)
                                .clickable { onDownloadClick() },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (downloadState?.status == "downloading") {
                                Text(
                                    text = "${downloadState.pct}%",
                                    color = pal.ink,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            } else {
                                ZaynGlyphIcon(
                                    when (downloadState?.status) {
                                        "queued" -> ZaynGlyph.CLOCK
                                        "paused" -> ZaynGlyph.PLAY
                                        "done" -> ZaynGlyph.CHECK
                                        "failed" -> ZaynGlyph.INFO
                                        else -> ZaynGlyph.DOWNLOAD
                                    },
                                    if (downloadState?.status == "done") Color.White else pal.ink,
                                    size = 24.dp,
                                )
                            }
                        }
                    }
                }
                // Meta (preview `.ep-meta`): S1 · E1 · 59m, plus the
                // real air date / score / Dubbed-Subbed when given,
                // and ✓ Watched when finished. Absent parts hide.
                val metaParts = buildList {
                    if (ep.season != null) add("S${ep.season}")
                    if (ep.episode != null) add("E${ep.episode}")
                    formatRuntimeMin(ep.runTimeMin)?.let { add(it) }
                    formatAirDate(ep.dateMs)?.let { add(it) }
                    ep.score?.takeIf { it > 0.0 && !it.isNaN() }
                        ?.let { add("★ %.1f".format(it)) }
                    if (ep.dub == "dubbed") add("Dubbed") else if (ep.dub == "subbed") add("Subbed")
                }
                if (metaParts.isNotEmpty() || watched) {
                    Text(
                        text = buildAnnotatedString {
                            append(metaParts.joinToString(" · "))
                            if (watched) {
                                if (metaParts.isNotEmpty()) append("  ·  ")
                                withStyle(
                                    SpanStyle(
                                        color = Color(0xFF4ADE80),
                                        fontWeight = FontWeight.Bold,
                                    ),
                                ) { append("✓ Watched") }
                            }
                        },
                        color = pal.ink2, fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                // Synopsis (preview `.ep-syn`): 12.5, 2 lines max.
                // A literal "null" description is absent, never shown.
                val desc = ep.description.trim()
                    .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                if (desc != null) {
                    Text(
                        text = desc, color = pal.ink2, fontSize = 12.5.sp,
                        lineHeight = 19.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 7.dp),
                    )
                }
                // (v2.1.40 Style A) Watch progress (preview
                // `.ep-prog`): 3dp bar, real fraction only.
                if (watchFraction != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 9.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(gradTrackBrush(pal)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(watchFraction.coerceIn(0.02f, 1f))
                                .height(3.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(ZaynTiles.playback.first, ZaynTiles.playback.second),
                                    ),
                                ),
                        )
                    }
                }
                // (v2.1.38) Download state line + thin gradient
                // progress bar — waiting/downloading/done per episode.
                if (downloadState != null) {
                    val dlText = when (downloadState.status) {
                        "queued" -> BrowseStrings.dlWaiting(bn) + " • " + BrowseStrings.dlTapCancel(bn)
                        "downloading" -> BrowseStrings.dlDownloading(downloadState.pct, bn) +
                            " • " + BrowseStrings.dlTapPause(bn)
                        "paused" -> BrowseStrings.dlPaused(bn)
                        "done" -> BrowseStrings.dlDone(bn)
                        "failed" -> BrowseStrings.dlFailed(bn)
                        else -> downloadState.status
                    }
                    Text(
                        text = dlText, color = pal.ink, fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 7.dp),
                    )
                    if (downloadState.status == "downloading" ||
                        downloadState.status == "queued" ||
                        downloadState.status == "paused"
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(gradTrackBrush(pal)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(
                                        (downloadState.pct.coerceIn(0, 100) / 100f)
                                            .coerceAtLeast(0.02f),
                                    )
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(ZaynTiles.update.first, ZaynTiles.update.second),
                                        ),
                                    ),
                            )
                        }
                    }
                }
            }
        }
        // Row divider (preview `.va .ep` border-bottom #1b1b21).
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .height(1.dp)
                .background(pal.line.copy(alpha = 0.55f)),
        )
    }
}

fun episodeLabel(ep: EpisodeRow): String {
    val epPart = if (ep.episode != null) "E${ep.episode}" else ""
    val seasonPart = if (ep.season != null) "S${ep.season} " else ""
    // (v2.1.29 null-fix) Literal "null" name is absent, not a title.
    val namePart = ep.name.trim()
        .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) } ?: ""
    val label = (seasonPart + epPart + if (namePart.isNotBlank()) " — $namePart" else "").trim()
    return label.ifBlank { "Episode" }
}

/** Cast figure: photo or initials tile + name + role. (v2.1.34)
 * Tappable when [onClick] is given — opens that actor's content
 * from the same provider. */
@Composable
fun CastFigure(pal: BrowsePalette, cast: CastMember, onClick: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .width(72.dp)
            .then(
                if (onClick != null) {
                    Modifier.clip(RoundedCornerShape(12.dp)).clickable { onClick() }
                } else {
                    Modifier
                },
            )
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val initials = cast.name.trim().split(Regex("\\s+")).take(2)
            .mapNotNull { it.firstOrNull()?.uppercaseChar()?.toString() }.joinToString("")
            .ifBlank { "?" }
        // (v2.1.23 Fix 8) Defense in depth: a literal "null" string
        // (JSON null stringified upstream, or the framework
        // org.json optString behaviour) is blank for both fields —
        // never feed "null" to PosterImage, never display it.
        val imageUrl = cast.image.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        val role = cast.role.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        // (v2.1.23 Fix 8) A real photo URL that fails to load falls
        // back to the initials tile (PosterImage reports the final
        // failure via onError; without it the circle stays a grey box).
        var imgFailed by remember(cast.image) { mutableStateOf(false) }
        if (imageUrl != null && !imgFailed) {
            PosterImage(
                url = imageUrl,
                targetMaxPx = 256,
                priority = true,
                noFade = true,
                contentDescription = cast.name,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(26.dp)),
                onError = { imgFailed = true },
            )
        } else {
            ZaynLetterTile(initials, ZaynTiles.forName(cast.name), size = 56.dp) {
                Text(text = initials, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = cast.name, color = pal.ink, fontSize = 11.5.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (role != null) {
            Text(text = role, color = pal.ink2, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * (v2.1.40 preview `.seasons`/`.season`) Season selector pills:
 * gap 8, padding 9x16, radius 999, min-height 40, 13 Bold; the
 * selected pill is white with black text, others are dark chips.
 * One pill per real season (+ Other for null-season episodes);
 * hidden entirely when there is only one season and no null-season
 * rows — no fake "Season 1" label. Horizontally scrollable so many
 * seasons stay reachable.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SeasonPills(
    pal: BrowsePalette,
    details: DetailsData,
    viewModel: BrowseViewModel,
    // (v2.1.44) Long-press a season pill: options menu for that
    // season (play / external / download season / watched).
    onSeasonLongClick: ((String) -> Unit)? = null,
) {
    val seasons = details.episodes.mapNotNull { it.season }.distinct().sorted()
    val hasNullSeason = details.episodes.any { it.season == null }
    if (seasons.size <= 1 && !hasNullSeason) return
    val options = seasons.map { it.toString() } +
        if (hasNullSeason) listOf("other") else emptyList()
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 18.dp),
        modifier = Modifier.padding(top = 12.dp),
    ) {
        itemsIndexed(options, key = { _, opt -> opt }, contentType = { _, _ -> "chip" }) { index, opt ->
            val selected = details.seasonSel == opt
            val label = when (opt) {
                "other" -> BrowseStrings.OTHER_EPISODES
                else -> {
                    val n = opt.toIntOrNull() ?: 1
                    val display = details.seasonNames[n]
                    if (!display.isNullOrBlank()) display else BrowseStrings.seasonLabel(n)
                }
            }
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .then(
                        if (selected) Modifier.background(gradSelectedBrush(pal))
                        else Modifier.background(gradChipBrush(pal))
                            .border(1.dp, pal.line, RoundedCornerShape(999.dp)),
                    )
                    .combinedClickable(
                        onClick = { viewModel.setDetailsSeason(opt) },
                        onLongClick = onSeasonLongClick?.let { cb -> { cb(opt) } },
                    )
                    .padding(horizontal = 18.dp, vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (selected) {
                        ZaynGlyphIcon(ZaynGlyph.CHECK, pal.onGradient, size = 16.dp)
                    } else {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(ZaynTiles.forIndex(index).first),
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = label,
                        color = if (selected) pal.onGradient else pal.ink,
                        fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** List footer: Load More / honest end state / error + retry (HTML :3767-3798). */
@Composable
fun ListFooter(
    pal: BrowsePalette,
    state: ListUiState,
    onLoadMore: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.error != null) {
            Text(text = state.error, color = pal.ink2, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onLoadMore, modifier = Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(999.dp)).background(gradChipBrush(pal)).border(1.dp, pal.line, RoundedCornerShape(999.dp))) {
                ZaynGlyphIcon(ZaynGlyph.UPDATE, ZaynTiles.update.first, size = 19.dp)
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = ZaynI18n.t("Retry"), color = pal.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            return
        }
        if (state.exhausted) {
            val text = when (state.endReason) {
                "cap-items", "cap-pages" -> BrowseStrings.stoppedAtLimit(state.items.size)
                else -> BrowseStrings.endOfList(state.items.size)
            }
            Text(text = text, color = pal.ink2, fontSize = 13.sp)
            return
        }
        TextButton(onClick = onLoadMore, enabled = !state.loadingMore, modifier = Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(999.dp)).background(gradChipBrush(pal)).border(1.dp, pal.line, RoundedCornerShape(999.dp))) {
            ZaynGlyphIcon(ZaynGlyph.PLUS, ZaynTiles.language.first, size = 19.dp)
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (state.loadingMore) BrowseStrings.LOADING else BrowseStrings.LOAD_MORE,
                color = pal.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Status / note text (search status, empty lines). */
@Composable
fun StatusLine(pal: BrowsePalette, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        ZaynIconTile(ZaynGlyph.INFO, ZaynTiles.general, size = 24.dp)
        Spacer(modifier = Modifier.width(9.dp))
        Text(
            text = text,
            color = pal.ink2,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Long-press menu sheet (v2.1.23 Fix 13 — EXACTLY like the approved preview
 * `cloud/longpress-menus-preview.html`, user-confirmed 2026-12-02):
 * a full-screen dimmed overlay (rgba(10,10,15,.55)) with a bottom-aligned
 * column that fades + slides up on open (250 ms fade, 320 ms slide with
 * the preview's cubic-bezier(.2,.9,.3,1.05)); tap outside dismisses
 * (Dialog onDismissRequest). Two variants:
 * - Continue Watching (cw != null): 16:9 content card on top (poster,
 *   "48m left" pill, S1 E1, title, green progress bar) + centred title +
 *   episode line + a dark sheet (#1c1c22, radius 28) with 5 rows —
 *   Go to details / Play manually / Start from beginning / Mark as
 *   watched / Remove (red). Every row is wired to a real function by
 *   the call sites — no toast-only, no placeholder rows.
 * - Any content (cw == null): portrait poster card (198dp, radius 24)
 *   + title + year + a sheet with 2 rows — Add to library (or Remove
 *   from library when already in it) / Mark as watched.
 * Colours are the preview's FIXED dark values (the overlay is dark in
 * both app modes — the preview is dark-only), so `pal` is kept only
 * for call-site stability and is not read here. Compose has no backdrop
 * blur, so the preview's blur(16px) is the scrim colour only (same
 * honest limit as the rest of the Smoky UI). The 450 ms hold itself
 * lives in the cards' combinedClickable (long-press consumes the
 * gesture, so no Details opens underneath — audit R6).
 * Honest gap vs the preview: the preview's episode-name line ("Chapter
 * One: ...") has no source — the app stores no episode titles
 * (HistoryEntry/CwEntry carry ep "S1 E1" only) — so the card shows ep +
 * title + progress, and the centred sub-line shows the ep only.
 * Nothing is faked.
 */
@Composable
fun LongPressMenu(
    pal: BrowsePalette,
    item: HomeItem,
    cw: CwEntry?,
    inLibrary: Boolean,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onPlay: () -> Unit,
    onPlayFromBeginning: (() -> Unit)?,
    onMarkWatched: () -> Unit,
    onLibraryToggle: () -> Unit,
    onRemove: (() -> Unit)?,
    // (v2.1.44) Details long-press (Play button / season /
    // episode): the full list-content options. All null at the
    // old call sites, which keep their exact previous rows.
    subtitle: String? = null,
    playLabel: String? = null,
    onPlayExternal: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    downloadLabel: String? = null,
    markWatchedLabel: String? = null,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        var visible by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { visible = true }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x8C000000))
                // (v2.1.29 Bug 10) Scrim tap dismisses — with
                // usePlatformDefaultWidth=false there is no "outside"
                // for the Dialog to catch, so the scrim itself must.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onDismiss() },
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(tween(200, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) +
                    slideInVertically(
                        tween(260, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)),
                    ) { it / 4 },
            ) {
                Column(
                    modifier = Modifier
                        .padding(horizontal = 28.dp)
                        .widthIn(max = 340.dp)
                        .fillMaxWidth()
                        // Consume taps on the sheet so they do not
                        // dismiss via the scrim (rows still click).
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { }
                        .padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 14.dp),
                ) {
                    if (cw != null) {
                        CwMenuCard(item, cw)
                        Text(
                            text = item.title,
                            style = gradHeadingStyle(pal, 19.sp, FontWeight.ExtraBold, forceDark = true),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                        )
                        if (cw.ep.isNotBlank()) {
                            Text(
                                text = cw.ep,
                                color = Color(0xFFA3A3A3),
                                fontSize = 13.5.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                            )
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            PosterImage(
                                url = item.poster,
                                headers = item.effectivePosterHeaders(),
                                contentDescription = item.title,
                                modifier = Modifier
                                    .width(120.dp)
                                    .aspectRatio(2f / 3f)
                                    .shadow(18.dp, RoundedCornerShape(24.dp))
                                    .clip(RoundedCornerShape(24.dp)),
                                fallbackTitle = item.title,
                                fallbackProvider = item.providerName,
                            )
                            Text(
                                text = item.title,
                                style = gradHeadingStyle(pal, 20.sp, FontWeight.ExtraBold, forceDark = true),
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    color = Color(0xFFA3A3A3),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            } else if (item.year.isNotBlank()) {
                                Text(
                                    text = item.year,
                                    color = Color(0xFFA3A3A3),
                                    fontSize = 14.sp,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                            .clip(RoundedCornerShape(26.dp))
                            // (v2.1.30) Near-opaque glass sheet:
                            // pal.panel is 6%-white glass, so posters
                            // showed through the menu rows (same
                            // unreadable-sheet bug as the provider
                            // picker). ~94% Smoky Noir keeps a hint
                            // of glass with fully readable rows; the
                            // overlay is dark in both modes and row
                            // text is fixed light, so the surface is
                            // fixed dark too (light pal.panel was
                            // white under light text).
                            .background(gradSheetBrush(pal, forceDark = true))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(26.dp)),
                    ) {
                        if (cw != null) {
                            MenuSheetRow("Go to details", MenuSheetIconKind.INFO, false, onDetails)
                            MenuSheetDivider()
                            MenuSheetRow("Play manually", MenuSheetIconKind.PLAY, false, onPlay)
                            if (onPlayFromBeginning != null) {
                                MenuSheetDivider()
                                MenuSheetRow("Start from beginning", MenuSheetIconKind.RESTART, false, onPlayFromBeginning)
                            }
                            MenuSheetDivider()
                            MenuSheetRow("Mark as watched", MenuSheetIconKind.CHECK, false, onMarkWatched)
                            if (onRemove != null) {
                                MenuSheetDivider()
                                MenuSheetRow("Remove", MenuSheetIconKind.TRASH, true, onRemove)
                            }
                        } else if (playLabel != null || onPlayExternal != null || onDownload != null) {
                            // (v2.1.44) Details long-press: same
                            // options as long-pressing content in
                            // a list, plus external player.
                            MenuSheetRow(playLabel ?: "Play", MenuSheetIconKind.PLAY, false, onPlay)
                            if (onPlayExternal != null) {
                                MenuSheetDivider()
                                MenuSheetRow(
                                    "Play in external player",
                                    MenuSheetIconKind.EXTERNAL, false, onPlayExternal,
                                )
                            }
                            if (onPlayFromBeginning != null) {
                                MenuSheetDivider()
                                MenuSheetRow(
                                    "Start from beginning",
                                    MenuSheetIconKind.RESTART, false, onPlayFromBeginning,
                                )
                            }
                            if (onDownload != null) {
                                MenuSheetDivider()
                                MenuSheetRow(
                                    downloadLabel ?: "Download",
                                    MenuSheetIconKind.DOWNLOAD, false, onDownload,
                                )
                            }
                            MenuSheetDivider()
                            MenuSheetRow(
                                if (inLibrary) "Remove from library" else "Add to library",
                                if (inLibrary) MenuSheetIconKind.MINUS else MenuSheetIconKind.PLUS,
                                false,
                                onLibraryToggle,
                            )
                            MenuSheetDivider()
                            MenuSheetRow(
                                markWatchedLabel ?: "Mark as watched",
                                MenuSheetIconKind.CHECK, false, onMarkWatched,
                            )
                        } else {
                            MenuSheetRow(
                                if (inLibrary) "Remove from library" else "Add to library",
                                if (inLibrary) MenuSheetIconKind.MINUS else MenuSheetIconKind.PLUS,
                                false,
                                onLibraryToggle,
                            )
                            MenuSheetDivider()
                            MenuSheetRow("Mark as watched", MenuSheetIconKind.CHECK, false, onMarkWatched)
                        }
                    }
                }
            }
        }
    }
}

/** 16:9 Continue Watching card inside the menu (preview `.ov-card.cw-card`). */
@Composable
private fun CwMenuCard(item: HomeItem, cw: CwEntry) {
    val frac = if (cw.durSec > 0) (cw.posSec.toFloat() / cw.durSec.toFloat()).coerceIn(0f, 1f) else 0f
    val remaining = cw.durSec - cw.posSec
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(20.dp)),
    ) {
        PosterImage(
            url = item.poster,
            headers = item.effectivePosterHeaders(),
            contentDescription = item.title,
            modifier = Modifier.fillMaxSize(),
            fallbackTitle = item.title,
            fallbackProvider = item.providerName,
        )
        if (cw.durSec > 0 && remaining > 0) {
            Text(
                text = formatRemaining(remaining),
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 10.dp, end = 10.dp)
                    .background(Brush.linearGradient(listOf(Color(0xCC3A3A3A), Color(0xCC000000))), RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0xB8000000)),
                    ),
                )
                .padding(start = 14.dp, end = 14.dp, top = 26.dp, bottom = 10.dp),
        ) {
            if (cw.ep.isNotBlank()) {
                Text(
                    text = cw.ep,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = item.title,
                color = Color.White,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 24.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(Brush.linearGradient(listOf(Color(0x663A3A3A), Color(0x661D1D1D)))),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(frac)
                        .height(4.dp)
                        .clip(RoundedCornerShape(99.dp))
                        // (v2.1.25 full-app audit) Smoky red-orange
                        // gradient, like the Downloads storage gauge:
                        // the GREEN #22C55E fill was a non-Smoky accent.
                        // Track stays White .28 — it sits over poster
                        // art and needs the contrast.
                        .background(gradSelectedBrushForDark(true)),
                )
            }
        }
    }
}

@Composable
private fun MenuSheetDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 61.dp)
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.14f)),
    )
}

@Composable
private fun MenuSheetRow(label: String, icon: MenuSheetIconKind, danger: Boolean, onClick: () -> Unit) {
    val color = Color(0xFFFFFFFF) // (v2.1.30 B&W) menu sheet is dark in both modes
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val (glyph, tile) = when (icon) {
            MenuSheetIconKind.INFO -> ZaynGlyph.INFO to ZaynTiles.language
            MenuSheetIconKind.PLAY -> ZaynGlyph.PLAY to ZaynTiles.playback
            MenuSheetIconKind.RESTART -> ZaynGlyph.CLOCK to ZaynTiles.media
            MenuSheetIconKind.CHECK -> ZaynGlyph.CHECK to ZaynTiles.update
            MenuSheetIconKind.TRASH -> ZaynGlyph.TRASH to ZaynTiles.playback
            MenuSheetIconKind.PLUS -> ZaynGlyph.PLUS to ZaynTiles.profiles
            MenuSheetIconKind.MINUS -> ZaynGlyph.X to ZaynTiles.profiles
            MenuSheetIconKind.EXTERNAL -> ZaynGlyph.SHARE to ZaynTiles.providers
            MenuSheetIconKind.DOWNLOAD -> ZaynGlyph.DOWNLOAD to ZaynTiles.update
        }
        ZaynIconTile(glyph, tile, size = 38.dp)
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            color = if (danger) ZaynTiles.playback.first else color,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private enum class MenuSheetIconKind { INFO, PLAY, RESTART, CHECK, TRASH, PLUS, MINUS, EXTERNAL, DOWNLOAD }

/** Filter chip (Library status chips + any single-select chip row). */
@Composable
fun FilterChip(pal: BrowsePalette, label: String, selected: Boolean, onClick: () -> Unit) {
    // (v2.1.25 full-app audit) Selected chip is the Smoky active
    // gradient #ff2d20 -> #ff7a18 via the palette (was the near-miss
    // #E8261C -> #FF7A1A pair).
    val bg = if (selected) gradSelectedBrush(pal) else gradChipBrush(pal)
    // (v2.1.29 C5) One chip spec app-wide: radius 999, pad 15/9,
    // 13.5sp SemiBold, inactive muted (was radius 18, pad 14/7, 13sp).
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .widthIn(max = 240.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .then(
                if (selected) Modifier else Modifier.border(BorderStroke(1.dp, pal.line), RoundedCornerShape(999.dp)),
            )
            .clickable { onClick() }
            .padding(horizontal = 17.dp, vertical = 11.dp),
    ) {
        if (selected) {
            ZaynGlyphIcon(ZaynGlyph.CHECK, pal.onGradient, size = 16.dp)
        } else {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(ZaynTiles.forName(label).first),
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = if (selected) pal.onGradient else pal.ink2,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}
