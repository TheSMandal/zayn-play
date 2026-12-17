package app.netlify.zaynplay.ui.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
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
import app.netlify.zaynplay.ui.home.PosterImage
import app.netlify.zaynplay.ui.home.limitTitleChars
import app.netlify.zaynplay.ui.home.GlassThemes
import app.netlify.zaynplay.ui.home.accentSurface
import app.netlify.zaynplay.ui.home.glassRimBrush
import app.netlify.zaynplay.ui.home.glassSheetBrush
import app.netlify.zaynplay.ui.home.glassSurface
import app.netlify.zaynplay.ui.home.inkSurface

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
    val gradient2: Color = Color(0xFFA9A9B3),
    // (v2.1.30 B&W) Text/icon colour ON the gradient.
    val onGradient: Color = Color(0xFF0A0A0B),
    // (TEST Liquid Glass v6) Text/icon on an ink-filled surface
    // (preview --onink) + faint tertiary text.
    val onInk: Color = Color(0xFF101014),
    val faint: Color = Color(0xFF8E8EA8),
)

// (v2.1.22) Dark is now the Smoky palette (see SmokyNoir.kt); the
// v2.1.21 dark values are superseded — the preview is dark-only and
// light mode keeps BrowseLightPalette unchanged below.
// (TEST Liquid Glass) Legacy names resolve to the chosen theme.
fun glassBrowsePalette(): BrowsePalette {
    val t = app.netlify.zaynplay.ui.home.GlassThemes.current
    return BrowsePalette(
        bg = t.bg2, panel = t.card2, panel2 = t.chip1, line = t.line,
        ink = t.ink, ink2 = t.muted, cardBorder = t.line,
        lineStrong = t.line,
        gradient1 = t.accent1, gradient2 = t.accent2,
        onGradient = t.onAccent,
        onInk = t.onInk,
        faint = t.faint,
    )
}
val BrowseDarkPalette: BrowsePalette get() = glassBrowsePalette()
val BrowseLightPalette: BrowsePalette get() = glassBrowsePalette()

val BrowseAccent = Color(0xFFFFFFFF) // (v2.1.30 B&W) legacy accent; call sites use pal.ink
val BrowseGold = Color(0xFFFFC94D) // (TEST Liquid Glass v6) preview gold star.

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

fun providerTileColor(name: String): Color = GlassThemes.current.accent1 // (TEST Liquid Glass v6) accent tile

/** (v2.1.23) Provider row under a poster: 24dp rounded tile with the
 * provider's first letter in white bold + the provider name in muted
 * 13sp. Search / Library / Downloads only — never Home (the provider
 * is already clear from Home's top tabs). */
@Composable
fun ProviderRow(name: String, muted: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(top = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .accentSurface(RoundedCornerShape(9.dp), elevation = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = name.first().uppercaseChar().toString(),
                color = GlassThemes.current.onAccent,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
        Spacer(modifier = Modifier.width(7.dp))
        Text(
            text = name,
            color = muted,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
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
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .width(sizes.cardW)
            .then(
                if (isTv) Modifier.border(
                    if (focused) 3.dp else 0.dp,
                    if (focused) pal.gradient1 else Color.Transparent,
                    RoundedCornerShape(14.dp),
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
            headers = item.posterHeaders,
            contentDescription = item.title.ifBlank { "Poster" },
            modifier = Modifier
                .size(width = sizes.cardW, height = sizes.posterH)
                .shadow(12.dp, RoundedCornerShape(14.dp), clip = false)
                .clip(RoundedCornerShape(14.dp))
                .border(1.dp, glassRimBrush(), RoundedCornerShape(14.dp)),
        )
        if (showTitle) {
            Spacer(modifier = Modifier.height(7.dp))
            Text(
                text = limitTitleChars(item.title.ifBlank { "Untitled" }, titleMaxChars),
                color = pal.ink,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 15.sp,
            )
            val hasYear = showYear && item.year.isNotBlank()
            val hasRating = showRating && item.rating != null
            if (hasYear || hasRating) {
                Text(
                    text = buildAnnotatedString {
                        if (hasYear) append(item.year)
                        if (hasYear && hasRating) append("  •  ")
                        if (hasRating) {
                            withStyle(SpanStyle(color = BrowseGold, fontWeight = FontWeight.Bold)) {
                                append("★")
                            }
                            append(" %.1f".format(item.rating))
                        }
                    },
                    color = pal.ink2, fontSize = 11.5.sp, maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (showProvider && item.providerName.isNotBlank()) {
            ProviderRow(name = item.providerName, muted = pal.ink2)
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
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(sizes.columns),
        state = gridState,
        contentPadding = PaddingValues(
            start = sizes.sidePad, end = sizes.sidePad,
            top = 8.dp, bottom = 112.dp, // (v2.1.30) clear the floating pill nav
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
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
fun BrowseHeader(
    pal: BrowsePalette,
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
) {
    // (TEST Liquid Glass v6) Large title 30sp bold tight +
    // subtitle 13.5 muted, glass circle back button.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .glassSurface(CircleShape, elevation = 10.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "‹", color = pal.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = pal.ink,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
                lineHeight = 34.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = pal.ink2, fontSize = 13.5.sp, lineHeight = 18.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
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
    // (TEST Liquid Glass v6) Glass pill chip, 34dp, 13.5 semibold;
    // quality/audio chips keep the glass pill with accent text.
    Box(
        modifier = Modifier
            .heightIn(min = 34.dp)
            .glassSurface(RoundedCornerShape(999.dp), elevation = if (quality) 10.dp else 8.dp)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 15.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (quality) pal.gradient1 else pal.ink,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** (TEST Liquid Glass v6) Episode row inside the grouped glass
 * container (radius26, padding6 — DetailsScreen): row min52,
 * radius20, 32dp accent-gradient icon tile (radius10); the
 * selected (Play-target) row is ink-filled with onInk text.
 * Real values only: absent meta/synopsis parts hide. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EpisodeRowView(
    pal: BrowsePalette,
    ep: EpisodeRow,
    titlePoster: String,
    onClick: () -> Unit,
    posterHeaders: Map<String, String> = emptyMap(),
    downloadState: EpisodeDownloadState? = null,
    bn: Boolean = false,
    onDownloadClick: (() -> Unit)? = null,
    selected: Boolean = false,
    watchFraction: Float? = null,
    watched: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    showDivider: Boolean = true,
) {
    val titleColor = if (selected) pal.onInk else pal.ink
    val subColor = if (selected) pal.onInk.copy(alpha = 0.72f) else pal.ink2
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .then(
                    if (selected) Modifier.inkSurface(RoundedCornerShape(20.dp), elevation = 10.dp)
                    else Modifier.clip(RoundedCornerShape(20.dp)),
                )
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // Accent icon tile 32dp radius10 (episode number when
            // real, else the play glyph).
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .then(
                        if (selected) Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.onInk.copy(alpha = 0.14f))
                            .border(1.dp, pal.onInk.copy(alpha = 0.30f), RoundedCornerShape(10.dp))
                        else Modifier.accentSurface(RoundedCornerShape(10.dp), elevation = 8.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = ep.episode?.toString() ?: "▶",
                    color = if (selected) pal.onInk else pal.onGradient,
                    fontSize = if (ep.episode != null) 13.sp else 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Top) {
                    val cleanName = ep.name.trim()
                        .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                    Text(
                        text = when {
                            cleanName != null && ep.episode != null -> "${ep.episode}. $cleanName"
                            cleanName != null -> cleanName
                            else -> episodeLabel(ep)
                        },
                        color = titleColor, fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold, lineHeight = 19.sp,
                        modifier = Modifier.weight(1f).padding(top = 5.dp),
                    )
                    if (onDownloadClick != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        val glyph = when (downloadState?.status) {
                            "downloading" -> "${downloadState.pct}%"
                            "queued" -> "⏳"
                            "paused" -> "▶"
                            "done" -> "✓"
                            "failed" -> "!"
                            else -> "⬇"
                        }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .then(
                                    when {
                                        downloadState?.status == "done" ->
                                            Modifier.accentSurface(CircleShape, elevation = 8.dp)
                                        selected -> Modifier
                                            .clip(CircleShape)
                                            .background(pal.onInk.copy(alpha = 0.14f))
                                            .border(1.dp, pal.onInk.copy(alpha = 0.30f), CircleShape)
                                        else -> Modifier.glassSurface(CircleShape, elevation = 6.dp)
                                    },
                                )
                                .clickable { onDownloadClick() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = glyph,
                                color = when {
                                    downloadState?.status == "done" -> pal.onGradient
                                    selected -> pal.onInk
                                    else -> pal.ink
                                },
                                fontSize = if (glyph.length > 2) 11.sp else 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                }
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
                                        color = Color(0xFF1F9D55),
                                        fontWeight = FontWeight.Bold,
                                    ),
                                ) { append("✓ Watched") }
                            }
                        },
                        color = subColor, fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                val desc = ep.description.trim()
                    .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                if (desc != null) {
                    Text(
                        text = desc, color = subColor, fontSize = 12.5.sp,
                        lineHeight = 17.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 5.dp),
                    )
                }
                if (watchFraction != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 9.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(
                                if (selected) pal.onInk.copy(alpha = 0.20f)
                                else pal.ink.copy(alpha = 0.12f),
                            ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(watchFraction.coerceIn(0.02f, 1f))
                                .height(4.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(
                                    Brush.linearGradient(listOf(pal.gradient1, pal.gradient2)),
                                ),
                        )
                    }
                }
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
                        text = dlText, color = titleColor, fontSize = 12.sp,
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
                                .background(
                                    if (selected) pal.onInk.copy(alpha = 0.20f)
                                    else pal.ink.copy(alpha = 0.12f),
                                ),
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
                                        Brush.linearGradient(listOf(pal.gradient1, pal.gradient2)),
                                    ),
                            )
                        }
                    }
                }
            }
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 56.dp, end = 12.dp)
                    .height(1.dp)
                    .background(pal.ink.copy(alpha = 0.10f)),
            )
        }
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
 * from the same provider. (TEST Liquid Glass v6) 60dp circle with
 * specular rim + shadow; initials on the accent gradient. */
@Composable
fun CastFigure(pal: BrowsePalette, cast: CastMember, onClick: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .width(76.dp)
            .then(
                if (onClick != null) {
                    Modifier.clip(RoundedCornerShape(20.dp)).clickable { onClick() }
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
        val imageUrl = cast.image.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        val role = cast.role.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        var imgFailed by remember(cast.image) { mutableStateOf(false) }
        if (imageUrl != null && !imgFailed) {
            PosterImage(
                url = imageUrl,
                contentDescription = cast.name,
                modifier = Modifier
                    .size(60.dp)
                    .shadow(10.dp, CircleShape, clip = false)
                    .clip(CircleShape)
                    .border(1.dp, glassRimBrush(), CircleShape),
                onError = { imgFailed = true },
            )
        } else {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .accentSurface(CircleShape, elevation = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initials, color = pal.onGradient,
                    fontSize = 17.sp, fontWeight = FontWeight.ExtraBold,
                )
            }
        }
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = cast.name, color = pal.ink, fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold, lineHeight = 15.sp,
            textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (role != null) {
            Text(
                text = role, color = pal.ink2, fontSize = 11.sp,
                textAlign = TextAlign.Center,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
    }
}

/**
 * Season selector pills (TEST Liquid Glass v6): glass pill 36dp,
 * selected ink-filled with onInk text, 13.5 semibold. One pill
 * per real season (+ Other for null-season episodes); hidden
 * entirely when there is only one season and no null-season
 * rows — no fake "Season 1" label.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SeasonPills(
    pal: BrowsePalette,
    details: DetailsData,
    viewModel: BrowseViewModel,
    onSeasonLongClick: ((String) -> Unit)? = null,
) {
    val seasons = details.episodes.mapNotNull { it.season }.distinct().sorted()
    val hasNullSeason = details.episodes.any { it.season == null }
    if (seasons.size <= 1 && !hasNullSeason) return
    val options = seasons.map { it.toString() } +
        if (hasNullSeason) listOf("other") else emptyList()
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        modifier = Modifier.padding(top = 12.dp),
    ) {
        itemsIndexed(options, key = { _, opt -> opt }, contentType = { _, _ -> "chip" }) { _, opt ->
            val selected = details.seasonSel == opt
            val label = when (opt) {
                "other" -> BrowseStrings.OTHER_EPISODES
                else -> {
                    val n = opt.toIntOrNull() ?: 1
                    val display = details.seasonNames[n]
                    if (!display.isNullOrBlank()) display else BrowseStrings.seasonLabel(n)
                }
            }
            val fg by animateColorAsState(
                if (selected) pal.onInk else pal.ink, tween(300), label = "seasonPillFg",
            )
            Box(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .then(
                        if (selected) Modifier.inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                        else Modifier.glassSurface(RoundedCornerShape(999.dp), elevation = 8.dp),
                    )
                    .combinedClickable(
                        onClick = { viewModel.setDetailsSeason(opt) },
                        onLongClick = onSeasonLongClick?.let { cb -> { cb(opt) } },
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label, color = fg,
                    fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

/** List footer (TEST Liquid Glass v6): glass card radius26,
 * primary ink pill button 52dp. Load More / honest end state /
 * error + retry — same states and actions as before. */
@Composable
fun ListFooter(
    pal: BrowsePalette,
    state: ListUiState,
    onLoadMore: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .glassSurface(RoundedCornerShape(26.dp), elevation = 14.dp)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.error != null) {
            Text(
                text = state.error, color = pal.ink2, fontSize = 13.5.sp,
                lineHeight = 19.sp, textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .height(52.dp)
                    .inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                    .clickable { onLoadMore() }
                    .padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "Retry", color = pal.onInk, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            return
        }
        if (state.exhausted) {
            val text = when (state.endReason) {
                "cap-items", "cap-pages" -> BrowseStrings.stoppedAtLimit(state.items.size)
                else -> BrowseStrings.endOfList(state.items.size)
            }
            Text(
                text = text, color = pal.ink2, fontSize = 13.5.sp,
                lineHeight = 19.sp, textAlign = TextAlign.Center,
            )
            return
        }
        Box(
            modifier = Modifier
                .height(52.dp)
                .inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                .clickable(enabled = !state.loadingMore) { onLoadMore() }
                .padding(horizontal = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (state.loadingMore) BrowseStrings.LOADING else BrowseStrings.LOAD_MORE,
                color = pal.onInk, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Status / scope note text (TEST Liquid Glass v6): 12.5 muted. */
@Composable
fun StatusLine(pal: BrowsePalette, text: String) {
    Text(
        text = text,
        color = pal.ink2,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        modifier = Modifier.padding(horizontal = 2.dp, vertical = 6.dp),
    )
}

/** (TEST Liquid Glass v6) Sheet grabber: 38x5 pill. */
@Composable
fun GlassGrabber(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .width(38.dp)
            .height(5.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(GlassThemes.current.ink.copy(alpha = 0.28f)),
    )
}

/** (TEST Liquid Glass v6) Empty / honest-state glass card, radius26. */
@Composable
fun GlassEmptyState(pal: BrowsePalette, text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .glassSurface(RoundedCornerShape(26.dp), elevation = 14.dp)
            .padding(horizontal = 20.dp, vertical = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text, color = pal.ink2, fontSize = 13.5.sp,
            lineHeight = 19.sp, textAlign = TextAlign.Center,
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
                .background(Color(0x73000000))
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
                            color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                        )
                        if (cw.ep.isNotBlank()) {
                            Text(
                                text = cw.ep,
                                color = Color.White.copy(alpha = 0.66f),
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
                                headers = item.posterHeaders,
                                contentDescription = item.title,
                                modifier = Modifier
                                    .width(120.dp)
                                    .aspectRatio(2f / 3f)
                                    .shadow(18.dp, RoundedCornerShape(24.dp), clip = false)
                                    .clip(RoundedCornerShape(24.dp))
                                    .border(1.dp, glassRimBrush(forceDark = true), RoundedCornerShape(24.dp)),
                            )
                            Text(
                                text = item.title,
                                color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    color = Color.White.copy(alpha = 0.66f),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            } else if (item.year.isNotBlank()) {
                                Text(
                                    text = item.year,
                                    color = Color.White.copy(alpha = 0.66f),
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
                            .shadow(24.dp, RoundedCornerShape(38.dp), clip = false)
                            .clip(RoundedCornerShape(38.dp))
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
                            .background(glassSheetBrush(), RoundedCornerShape(38.dp))
                            .border(1.dp, glassRimBrush(), RoundedCornerShape(38.dp))
                            .padding(top = 10.dp, bottom = 6.dp),
                    ) {
                        GlassGrabber(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(bottom = 8.dp),
                        )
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
            .shadow(16.dp, RoundedCornerShape(24.dp), clip = false)
            .clip(RoundedCornerShape(24.dp))
            .border(1.dp, glassRimBrush(forceDark = true), RoundedCornerShape(24.dp)),
    ) {
        PosterImage(
            url = item.poster,
            headers = item.posterHeaders,
            contentDescription = item.title,
            modifier = Modifier.fillMaxSize(),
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
                    .glassSurface(RoundedCornerShape(999.dp), elevation = 8.dp, forceDark = true)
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
                    .background(Color.White.copy(alpha = 0.28f)),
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
                        .background(Brush.linearGradient(listOf(GlassThemes.current.accent1, GlassThemes.current.accent2))),
                )
            }
        }
    }
}

@Composable
private fun MenuSheetDivider() {
    // (v2.1.25 full-app audit) Smoky line (White .14), was 7% white.
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(GlassThemes.current.ink.copy(alpha = 0.12f)))
}

@Composable
private fun MenuSheetRow(label: String, icon: MenuSheetIconKind, danger: Boolean, onClick: () -> Unit) {
    // (v2.1.25 full-app audit) Danger is the Smoky danger red
    // #EF5350, was #F87171.
    val color = if (danger) Color(0xFFFF453A) else GlassThemes.current.ink // (TEST Liquid Glass v6) sheet follows the theme; danger is red
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Medium,
        )
        MenuSheetIcon(kind = icon, color = color)
    }
}

private enum class MenuSheetIconKind { INFO, PLAY, RESTART, CHECK, TRASH, PLUS, MINUS, EXTERNAL, DOWNLOAD }

/** Preview SVG path data, same Feather idiom as SmokyBrowseIcon (24x24, stroke 2, round caps/joins; circles as two-arc paths; PLAY is a filled triangle). */
private const val MENU_ICON_INFO = "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z M12 16v-4 M12 8h.01"
private const val MENU_ICON_PLAY = "M8 5.5v13l11-6.5z"
private const val MENU_ICON_RESTART = "M3 12a9 9 0 1 0 3-6.7 M3 4v5h5"
private const val MENU_ICON_CHECK = "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z M8.5 12.2l2.5 2.5 4.5-5.2"
private const val MENU_ICON_TRASH = "M4 7h16 M9 7V5h6v2 M6.5 7l1 13h9l1-13 M10 11v6 M14 11v6"
private const val MENU_ICON_PLUS = "M12 5v14 M5 12h14"
private const val MENU_ICON_MINUS = "M5 12h14"
// Feather external-link / download, same idiom as above.
private const val MENU_ICON_EXTERNAL = "M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6 M15 3h6v6 M10 14L21 3"
private const val MENU_ICON_DOWNLOAD = "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4 M7 10l5 5 5-5 M12 15V3"

@Composable
private fun MenuSheetIcon(kind: MenuSheetIconKind, color: Color, size: Dp = 22.dp) {
    val pathData = when (kind) {
        MenuSheetIconKind.INFO -> MENU_ICON_INFO
        MenuSheetIconKind.PLAY -> MENU_ICON_PLAY
        MenuSheetIconKind.RESTART -> MENU_ICON_RESTART
        MenuSheetIconKind.CHECK -> MENU_ICON_CHECK
        MenuSheetIconKind.TRASH -> MENU_ICON_TRASH
        MenuSheetIconKind.PLUS -> MENU_ICON_PLUS
        MenuSheetIconKind.MINUS -> MENU_ICON_MINUS
        MenuSheetIconKind.EXTERNAL -> MENU_ICON_EXTERNAL
        MenuSheetIconKind.DOWNLOAD -> MENU_ICON_DOWNLOAD
    }
    val filled = kind == MenuSheetIconKind.PLAY
    val vector = remember(kind, color) {
        ImageVector.Builder(
            name = "menu-${kind.name.lowercase()}",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = PathParser().parsePathString(pathData).toNodes(),
            pathFillType = PathFillType.NonZero,
            stroke = if (filled) null else SolidColor(color),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            fill = if (filled) SolidColor(color) else null,
        ).build()
    }
    Box(
        modifier = Modifier.size(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = rememberVectorPainter(image = vector),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = Modifier.size(size),
        )
    }
}

/** Filter chip (TEST Liquid Glass v6): glass pill 34dp, 13.5
 * semibold; selected is ink-filled with onInk text. */
@Composable
fun FilterChip(pal: BrowsePalette, label: String, selected: Boolean, onClick: () -> Unit) {
    val fg by animateColorAsState(
        if (selected) pal.onInk else pal.ink2, tween(300), label = "filterChipFg",
    )
    Box(
        modifier = Modifier
            .widthIn(max = 240.dp)
            .heightIn(min = 34.dp)
            .then(
                if (selected) Modifier.inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                else Modifier.glassSurface(RoundedCornerShape(999.dp), elevation = 8.dp),
            )
            .clickable { onClick() }
            .padding(horizontal = 15.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
