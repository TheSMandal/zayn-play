package app.netlify.zaynplay.ui.browse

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.HomeItem
import app.netlify.zaynplay.ui.home.PosterImage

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
    val gradient1: Color = Color(0xFFFF2D20),
    val gradient2: Color = Color(0xFFFF7A18),
)

// (v2.1.22) Dark is now the Smoky palette (see SmokyNoir.kt); the
// v2.1.21 dark values are superseded — the preview is dark-only and
// light mode keeps BrowseLightPalette unchanged below.
val BrowseDarkPalette = BrowsePalette(
    bg = Color.Transparent,
    panel = Color.White.copy(alpha = 0.06f),
    panel2 = Color.White.copy(alpha = 0.06f),
    line = Color.White.copy(alpha = 0.14f),
    ink = Color(0xFFF5F5F4),
    ink2 = Color(0xFFB8B8C4),
    cardBorder = Color.White.copy(alpha = 0.14f),
    lineStrong = Color.White.copy(alpha = 0.18f),
    gradient1 = Color(0xFFFF2D20),
    gradient2 = Color(0xFFFF7A18),
)

val BrowseLightPalette = BrowsePalette(
    bg = Color(0xFFEEF0F3),
    panel = Color(0xFFFFFFFF),
    panel2 = Color(0xFFE8EAEF),
    line = Color(0xFFDDE1E8),
    ink = Color(0xFF131720),
    ink2 = Color(0xFF4C5566),
    cardBorder = Color(0x1428304D),
    lineStrong = Color(0xFFDDE1E8),
)

val BrowseAccent = Color(0xFFE8261C)
val BrowseAccent2 = Color(0xFFFF7A1A)
val BrowseGold = Color(0xFFE1B101)

data class BrowseSizes(val sidePad: Dp, val cardW: Dp, val posterH: Dp, val columns: Int)

fun browseSizesFor(form: String): BrowseSizes = when (form) {
    "tablet" -> BrowseSizes(22.dp, 128.dp, 181.dp, 5)
    "tv" -> BrowseSizes(30.dp, 158.dp, 224.dp, 6)
    else -> BrowseSizes(14.dp, 112.dp, 158.dp, 3)
}

fun gridColumnsFor(form: String): Int = browseSizesFor(form).columns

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
            contentDescription = item.title.ifBlank { "Poster" },
            modifier = Modifier
                .size(width = sizes.cardW, height = sizes.posterH)
                .clip(RoundedCornerShape(13.dp))
                .border(1.dp, pal.cardBorder, RoundedCornerShape(13.dp)),
        )
        if (showTitle) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = item.title.ifBlank { "Untitled" },
                color = pal.ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 15.sp,
            )
            val small = buildList {
                if (item.year.isNotBlank()) add(item.year)
                if (item.rating != null) add("★ %.1f".format(item.rating))
            }.joinToString("  •  ")
            if (small.isNotBlank()) {
                Text(text = small, color = pal.ink2, fontSize = 11.5.sp, maxLines = 1)
            }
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
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(sizes.columns),
        state = gridState,
        contentPadding = PaddingValues(
            start = sizes.sidePad, end = sizes.sidePad,
            top = 8.dp, bottom = 96.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (header != null) {
            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { header() }
        }
        items(items, key = { it.id }) { item ->
            BrowseContentCard(
                pal = pal, sizes = sizes, item = item, showTitle = showTitle, isTv = isTv,
                onClick = { onOpen(item) },
                onLongClick = onLongPress?.let { { it(item) } },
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
        Text(
            text = "‹",
            color = pal.ink,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onBack() }
                .padding(end = 12.dp),
        )
        Text(
            text = title,
            color = pal.ink,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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

/** Genre chip — display-only, never tappable (audit §4.4). */
@Composable
fun GenreChip(pal: BrowsePalette, text: String) {
    // (v2.1.22) Preview `.dchip`: padding 8/15px, radius 999px,
    // border rgba(255,255,255,.2), bg rgba(255,255,255,.05),
    // 13.5px weight 600 — in dark mode. Light mode keeps the
    // v2.1.21 chip (panel2 bg, line border, 12px).
    val dark = isSystemInDarkTheme()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (dark) Color.White.copy(alpha = 0.05f) else pal.panel2)
            .border(
                1.dp,
                if (dark) Color.White.copy(alpha = 0.20f) else pal.line,
                RoundedCornerShape(999.dp),
            )
            .padding(horizontal = 15.dp, vertical = 8.dp),
    ) {
        Text(
            text = text, color = pal.ink,
            fontSize = if (dark) 13.5.sp else 12.sp,
            fontWeight = if (dark) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/** Episode row (button.ep equivalent): poster thumb + label + description + Dubbed/Subbed. */
@Composable
fun EpisodeRowView(
    pal: BrowsePalette,
    ep: EpisodeRow,
    titlePoster: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(pal.panel)
            .clickable { onClick() }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PosterImage(
            url = ep.posterUrl.ifBlank { titlePoster },
            contentDescription = ep.name.ifBlank { "Episode" },
            modifier = Modifier
                .size(width = 64.dp, height = 36.dp)
                .clip(RoundedCornerShape(6.dp)),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = episodeLabel(ep),
                color = pal.ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = buildList {
                if (ep.description.isNotBlank()) add(ep.description)
                if (ep.dub == "dubbed") add("Dubbed") else if (ep.dub == "subbed") add("Subbed")
            }.joinToString(" • ")
            if (sub.isNotBlank()) {
                Text(text = sub, color = pal.ink2, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(text = "▶", color = BrowseAccent, fontSize = 16.sp)
    }
}

fun episodeLabel(ep: EpisodeRow): String {
    val epPart = if (ep.episode != null) "E${ep.episode}" else ""
    val seasonPart = if (ep.season != null) "S${ep.season} " else ""
    val namePart = ep.name.ifBlank { "" }
    val label = (seasonPart + epPart + if (namePart.isNotBlank()) " — $namePart" else "").trim()
    return label.ifBlank { "Episode" }
}

/** Cast figure: photo or initials tile + name + role. */
@Composable
fun CastFigure(pal: BrowsePalette, cast: CastMember) {
    Column(
        modifier = Modifier.width(72.dp),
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
                contentDescription = cast.name,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(28.dp)),
                onError = { imgFailed = true },
            )
        } else {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(pal.panel2),
                contentAlignment = Alignment.Center,
            ) {
                // (v2.1.22) Preview `.ca`: 56px circle, 17px/800 initials
                // (the preview's per-person mock gradient colours carry
                // no rule for which person gets which colour — the
                // native glass tile stands, listed in REPORT.md).
                Text(text = initials, color = pal.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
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
 * Season picker (Compose dropdown menu, Q9). Hidden entirely when ≤ 1 season
 * and no null-season episodes — no fake "Season 1" label.
 */
@Composable
fun SeasonPicker(
    pal: BrowsePalette,
    details: DetailsData,
    viewModel: BrowseViewModel,
) {
    val options = viewModel.seasonOptions(details)
    val hasNullSeason = details.episodes.any { it.season == null }
    val seasonCount = details.episodes.mapNotNull { it.season }.distinct().size
    if (seasonCount <= 1 && !hasNullSeason) return
    var expanded by remember { mutableStateOf(false) }
    val label = when (details.seasonSel) {
        "all" -> BrowseStrings.ALL_SEASONS
        "other" -> BrowseStrings.OTHER_EPISODES
        else -> BrowseStrings.seasonLabel(details.seasonSel.toIntOrNull() ?: 1)
    }
    Box {
        Text(
            text = "$label ▾",
            color = pal.ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(pal.panel2)
                .clickable { expanded = true }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (opt in options) {
                val optLabel = when (opt) {
                    "all" -> BrowseStrings.ALL_SEASONS
                    "other" -> BrowseStrings.OTHER_EPISODES
                    else -> {
                        val n = opt.toIntOrNull() ?: 1
                        val display = details.seasonNames[n]
                        if (!display.isNullOrBlank()) display else BrowseStrings.seasonLabel(n)
                    }
                }
                DropdownMenuItem(
                    text = { Text(optLabel) },
                    onClick = {
                        viewModel.setDetailsSeason(opt)
                        expanded = false
                    },
                )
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
            TextButton(onClick = onLoadMore) {
                Text(text = "Retry", color = BrowseAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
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
        TextButton(onClick = onLoadMore, enabled = !state.loadingMore) {
            Text(
                text = if (state.loadingMore) BrowseStrings.LOADING else BrowseStrings.LOAD_MORE,
                color = BrowseAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Status / note text (search status, empty lines). */
@Composable
fun StatusLine(pal: BrowsePalette, text: String) {
    Text(
        text = text,
        color = pal.ink2,
        fontSize = 13.sp,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

/**
 * Long-press menu sheet (HTML :11531-11753): bottom-sheet options differ by
 * context. Implemented as a dialog (no bottom-sheet dependency in Browse v1);
 * the 550 ms gesture + synthetic-click suppression live in the card's
 * combinedClickable (long-press consumes the gesture, so no Details opens
 * underneath — audit R6).
 */
@Composable
fun LongPressMenu(
    pal: BrowsePalette,
    title: String,
    isCw: Boolean,
    inLibrary: Boolean,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onPlay: () -> Unit,
    onPlayFromBeginning: (() -> Unit)?,
    onMarkWatched: () -> Unit,
    onLibraryToggle: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title, color = pal.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                MenuOption("Go to details", onDetails)
                MenuOption("Play", onPlay)
                if (onPlayFromBeginning != null) MenuOption("Start from beginning", onPlayFromBeginning)
                MenuOption("Mark as watched", onMarkWatched)
                MenuOption(if (inLibrary) "Remove from library" else "Add to library", onLibraryToggle)
                if (onRemove != null) MenuOption("Remove", onRemove, danger = true)
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = pal.ink2) }
        },
    )
}

@Composable
private fun MenuOption(label: String, onClick: () -> Unit, danger: Boolean = false) {
    Text(
        text = label,
        color = if (danger) BrowseAccent else Color.Unspecified,
        fontSize = 15.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 10.dp),
    )
}

/** Filter chip (Library status chips + any single-select chip row). */
@Composable
fun FilterChip(pal: BrowsePalette, label: String, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) Brush.horizontalGradient(listOf(BrowseAccent, BrowseAccent2)) else null
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .then(
                if (bg != null) Modifier.background(bg)
                else Modifier.background(pal.panel2).border(BorderStroke(1.dp, pal.line), RoundedCornerShape(18.dp)),
            )
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else pal.ink,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
