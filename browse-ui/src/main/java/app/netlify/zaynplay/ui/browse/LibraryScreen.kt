package app.netlify.zaynplay.ui.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import app.netlify.zaynplay.ui.home.PosterImage

/**
 * (Phase 2 native Browse) Library / Watchlist (audit §7). Room reads only
 * (`library` arm on appearance + after every local write; `progressAll`
 * for Watch History) — no network, no provider state, no paging.
 *
 * Rules carried over: 4 filters (All/Watching/Plan to Watch/Completed),
 * library card → Details with the real type (series keeps `series`)
 * and blank `data`, progress text `N watched • E<n>` when
 * progressSec > 0, History lists finished titles too, Plan-to-Watch
 * `.added` iff status == 'plantowatch', toggleLibrary vs
 * toggleLibraryMembership differ deliberately (see BrowseViewModel).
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
    var lpHistory by remember { mutableStateOf<HistoryEntry?>(null) }

    val filtered = viewModel.filteredLibraryEntries()
    val filters = listOf(
        "all" to "All",
        "watching" to "Watching",
        "plantowatch" to "Plan to Watch",
        "completed" to "Completed",
    )

    // (v2.1.23 Fix 6, refined: Home-aligned) Edge-to-edge: the root
    // Column starts at y=0, so the title needs statusBarsPadding()
    // AND its own top padding is 10dp (was 6dp) — the title then
    // starts at statusBar + 10dp, exactly Home's AppBar top
    // (HomeScreen AppBar: statusBarsPadding + top 10dp).
    Column(modifier = Modifier.fillMaxSize().background(pal.bg).statusBarsPadding()) {
        // (v2.1.22) Preview `.pg-h` / `.pg-sub`: page title 22px/800 +
        // subtitle 13px muted, no header bar (the preview's Library
        // phone has none; system Back / the dock navigate away). The
        // native Bengali note is kept verbatim (strict single-language
        // rule — NOT rewritten to the preview's English subtitle).
        Text(
            text = BrowseStrings.LIBRARY_TITLE,
            color = pal.ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
        )
        Text(
            text = BrowseStrings.LIBRARY_NOTE,
            color = pal.ink2, fontSize = 13.sp,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((key, label) in filters) {
                FilterChip(pal, label, lib.filter == key) { viewModel.setLibraryFilter(key) }
            }
        }
        LazyVerticalGrid(
            columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(sizes.columns),
            state = gridState,
            modifier = Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = sizes.sidePad, end = sizes.sidePad,
                top = 8.dp, bottom = 24.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (filtered.isEmpty() && !lib.loading) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    StatusLine(pal, BrowseStrings.LIB_EMPTY)
                }
            }
            items(filtered, key = { it.id }) { entry ->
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
                    )
                    if (entry.progressSec > 0) {
                        val progressText = buildString {
                            append("Watched")
                            if (entry.progressEp.isNotBlank()) append(" • ${entry.progressEp}")
                        }
                        Text(
                            text = progressText,
                            color = pal.ink2,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp).width(sizes.cardW),
                        )
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = BrowseStrings.WATCH_HISTORY,
                    color = pal.ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 18.dp, bottom = 8.dp),
                )
            }
            if (lib.history.isEmpty() && !lib.loading) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    StatusLine(pal, BrowseStrings.HIST_EMPTY)
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    for (hist in lib.history) {
                        HistoryRow(pal, hist,
                            onPlay = { viewModel.playHistory(hist) },
                            onLongPress = { lpHistory = hist },
                        )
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
            title = entry.title,
            isCw = false,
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

    lpHistory?.let { hist ->
        LongPressMenu(
            pal = pal,
            title = hist.title,
            isCw = true,
            inLibrary = state.library.entries.any { it.url == hist.url },
            onDismiss = { lpHistory = null },
            onDetails = {
                lpHistory = null
                viewModel.navigateTo(
                    BrowseDestination.Details(
                        HomeItem(
                            id = "cw-${hist.base}", title = hist.title,
                            type = if (hist.ep.isNotBlank()) "series" else "movie",
                            poster = hist.poster, year = "", rating = null, url = hist.url,
                            apiName = hist.providerName, providerName = hist.providerName, mainUrl = "",
                        ),
                    ),
                )
            },
            onPlay = { lpHistory = null; viewModel.playHistory(hist) },
            onPlayFromBeginning = { lpHistory = null; viewModel.playFromBeginning(hist) },
            onMarkWatched = {
                lpHistory = null
                val entry = state.library.entries.firstOrNull { it.url == hist.url }
                if (entry != null) viewModel.markWatched(entry)
            },
            onLibraryToggle = {
                lpHistory = null
                val entry = state.library.entries.firstOrNull { it.url == hist.url }
                if (entry != null) viewModel.toggleLibraryMembership(entry)
                else viewModel.addToLibraryAsPlanToWatch(
                    HomeItem(
                        id = "cw-${hist.base}", title = hist.title,
                        type = if (hist.ep.isNotBlank()) "series" else "movie",
                        poster = hist.poster, year = "", rating = null, url = hist.url,
                        apiName = hist.providerName, providerName = hist.providerName, mainUrl = "",
                    ),
                )
            },
            onRemove = { lpHistory = null; viewModel.removeFromContinueWatching(hist) },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(
    pal: BrowsePalette,
    hist: HistoryEntry,
    onPlay: () -> Unit,
    onLongPress: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(pal.panel)
            .combinedClickable(onClick = onPlay, onLongClick = onLongPress)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PosterImage(
            url = hist.poster,
            contentDescription = hist.title,
            modifier = Modifier
                .width(56.dp)
                .height(80.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = hist.title, color = pal.ink, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val sub = buildList {
                if (hist.ep.isNotBlank()) add(hist.ep)
                if (hist.durSec > 0) add(formatMmss(hist.posSec))
            }.joinToString(" • ")
            if (sub.isNotBlank()) {
                Text(text = sub, color = pal.ink2, fontSize = 12.sp, maxLines = 1)
            }
        }
        Text(text = "▶", color = BrowseAccent, fontSize = 16.sp)
    }
}
