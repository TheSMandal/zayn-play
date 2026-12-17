package app.netlify.zaynplay.ui.browse

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.HomeItem
import app.netlify.zaynplay.ui.home.GlassSpring
import app.netlify.zaynplay.ui.home.GlassWallpaper
import app.netlify.zaynplay.ui.home.glassSurface
import app.netlify.zaynplay.ui.home.inkSurface

/**
 * (Phase 2 native Browse) Library / Watchlist (audit §7). Room reads only
 * (`library` arm on appearance + after every local write; `progressAll`
 * still loads the history rows into state, but they are NOT displayed
 * here anymore — v2.1.23 Fix 14) — no network, no provider state, no paging.
 *
 * Rules carried over: 3 filters (Watching/Plan to Watch/Completed) —
 * (v2.1.23 Fix 14) the "All" filter and the Watch History section at the
 * bottom are REMOVED; only the three real lists work (real Room data,
 * real status, tappable to Details). Library card → Details with the
 * real type (series keeps `series`) and blank `data`, progress text
 * `N watched • E<n>` when progressSec > 0, Plan-to-Watch `.added` iff
 * status == 'plantowatch', toggleLibrary vs toggleLibraryMembership
 * differ deliberately (see BrowseViewModel).
 */
@Composable
fun LibraryScreen(
    pal: BrowsePalette,
    sizes: BrowseSizes,
    isTv: Boolean,
    viewModel: BrowseViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val lib = state.library
    val gridState = rememberLazyGridState()
    var lpEntry by remember { mutableStateOf<LibraryEntry?>(null) }
    // (v2.1.23 Fix 19) Selected language: English -> English texts,
    // Bengali -> Bengali texts; other languages fall back to English.
    val bn = viewModel.isBengali()

    val filtered = viewModel.filteredLibraryEntries()
    // (v2.1.23 Fix 14) Only the three real lists — no "All".
    val filters = listOf("watching", "plantowatch", "completed")

    // (v2.1.23 Fix 6, refined: Home-aligned) Edge-to-edge: the root
    // Column starts at y=0, so the title needs statusBarsPadding()
    // AND its own top padding is 10dp (was 6dp) — the title then
    // starts at statusBar + 10dp, exactly Home's AppBar top
    // (HomeScreen AppBar: statusBarsPadding + top 10dp).
    Box(modifier = Modifier.fillMaxSize()) {
    GlassWallpaper()
    Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
        // (v2.1.22) Preview `.pg-h` / `.pg-sub`: page title 22px/800 +
        // subtitle 13px muted, no header bar (the preview's Library
        // phone has none; system Back / the dock navigate away).
        // (v2.1.23 Fix 19) The subtitle follows the selected language
        // (was hardcoded Bengali); the preview's English subtitle text
        // itself is NOT used — the note is the native one, translated.
        // (TEST Liquid Glass v6) Large title 30sp bold tight +
        // subtitle 13.5 muted.
        Text(
            text = BrowseStrings.libraryTitle(bn),
            color = pal.ink, fontSize = 30.sp, fontWeight = FontWeight.Bold,
            letterSpacing = (-0.6).sp, lineHeight = 34.sp,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp),
        )
        Text(
            text = BrowseStrings.libraryNote(bn),
            color = pal.ink2, fontSize = 13.5.sp, lineHeight = 18.sp,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp),
        )
        // (TEST Liquid Glass v6) Segmented control (.libseg):
        // glass pill container padding4, sliding ink thumb
        // (GlassSpring 550ms), buttons 36dp 13sp semibold.
        val selectedIndex = filters.indexOf(lib.filter).coerceAtLeast(0)
        val slide = remember { Animatable(selectedIndex.toFloat()) }
        LaunchedEffect(selectedIndex) {
            if (slide.value != selectedIndex.toFloat()) {
                slide.animateTo(selectedIndex.toFloat(), tween(550, easing = GlassSpring))
            }
        }
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassSurface(RoundedCornerShape(999.dp), elevation = 14.dp)
                    .padding(4.dp),
            ) {
                val slot = maxWidth / filters.size
                Box(
                    modifier = Modifier
                        .width(slot)
                        .height(36.dp)
                        .offset(x = slot * slide.value)
                        .inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp),
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    for (key in filters) {
                        val selected = lib.filter == key
                        val fg by animateColorAsState(
                            if (selected) pal.onInk else pal.ink2,
                            tween(300), label = "libSegFg",
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { viewModel.setLibraryFilter(key) }
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = BrowseStrings.libFilterLabel(key, bn),
                                color = fg, fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1, softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        LazyVerticalGrid(
            columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(sizes.columns),
            state = gridState,
            modifier = Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = sizes.sidePad, end = sizes.sidePad,
                top = 14.dp, bottom = 128.dp, // clear the floating 68dp tab bar (bottom 22)
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // (v2.1.29 Bug 21) Error rendered honestly with retry —
            // failure used to render as "library empty".
            if (lib.error != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .glassSurface(RoundedCornerShape(26.dp), elevation = 14.dp)
                            .padding(horizontal = 20.dp, vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = lib.error, color = pal.ink2, fontSize = 13.5.sp,
                            lineHeight = 19.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Box(
                            modifier = Modifier
                                .padding(top = 14.dp)
                                .height(52.dp)
                                .inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                                .clickable { viewModel.loadLibrary() }
                                .padding(horizontal = 28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = BrowseStrings.retry(bn),
                                color = pal.onInk, fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            } else if (lib.loading && filtered.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    GlassEmptyState(pal, BrowseStrings.loading(bn))
                }
            } else if (filtered.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    GlassEmptyState(pal, BrowseStrings.libEmpty(bn))
                }
            }
            items(filtered, key = { it.id }, contentType = { "poster" }) { entry ->
                val item = HomeItem(
                    id = "lib-${entry.id}",
                    title = entry.title,
                    type = entry.type,
                    poster = entry.poster,
                    year = entry.year,
                    rating = null,
                    url = entry.url,
                    apiName = entry.providerName,
                    providerName = entry.providerName,
                    mainUrl = "",
                )
                Column {
                    BrowseContentCard(
                        pal = pal, sizes = sizes, item = item,
                        showTitle = state.bottomTitles, isTv = isTv,
                        onClick = { viewModel.navigateTo(BrowseDestination.Details(item)) },
                        onLongClick = { lpEntry = entry },
                        showProvider = true,
                        // (v2.1.27 Fix 6) "What posters show" + "Title max length".
                        showYear = state.posterShowYear,
                        showRating = state.posterShowRating,
                        titleMaxChars = state.titleMaxChars,
                    )
                    if (entry.progressSec > 0) {
                        val progressText = buildString {
                            append(BrowseStrings.watchedLabel(bn))
                            if (entry.progressEp.isNotBlank()) append(" • ${entry.progressEp}")
                        }
                        Text(
                            text = progressText,
                            color = pal.ink2,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp).width(sizes.cardW),
                        )
                    }
                }
            }
        }
    }
    }

    lpEntry?.let { entry ->
        val item = HomeItem(
            id = "lib-${entry.id}", title = entry.title, type = entry.type,
            poster = entry.poster, year = entry.year, rating = null, url = entry.url,
            apiName = entry.providerName, providerName = entry.providerName, mainUrl = "",
        )
        LongPressMenu(
            pal = pal,
            item = item,
            cw = null,
            inLibrary = true,
            onDismiss = { lpEntry = null },
            onDetails = { lpEntry = null; viewModel.navigateTo(BrowseDestination.Details(item)) },
            onPlay = { lpEntry = null; viewModel.playItem(item) },
            onPlayFromBeginning = null,
            onMarkWatched = { lpEntry = null; viewModel.markWatched(entry) },
            onLibraryToggle = { lpEntry = null; viewModel.toggleLibraryMembership(entry) },
            onRemove = null,
        )
    }
}
