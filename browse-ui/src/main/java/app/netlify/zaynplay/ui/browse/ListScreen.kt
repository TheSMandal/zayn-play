package app.netlify.zaynplay.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.netlify.zaynplay.ui.home.CwEntry
import app.netlify.zaynplay.ui.home.HomeItem
import kotlinx.coroutines.flow.collectLatest

/**
 * (Phase 2 native Browse) List — Movies + Series browsing are the SAME
 * screen (audit §5): the only difference is which slice of the provider
 * shell is paged. Kinds: trending / series / movies / cw / numeric section.
 *
 * Rules carried over: page 1 from the already-loaded feed slices (a
 * homeFeed call when the slices are absent), fixed kinds never page,
 * whole/section paging with the 10-page / 500-item caps, the zero-new-ids
 * probe (exactly one probe page, never a loop), `no_content` = end of list,
 * cancel-on-leave, late-reply discard by token/kind guard, Load More button
 * + sentinel (200 px root margin ≈ end-reached) + honest footer.
 */
@Composable
fun ListScreen(
    pal: BrowsePalette,
    sizes: BrowseSizes,
    isTv: Boolean,
    viewModel: BrowseViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val list = state.list
    val gridState = rememberLazyGridState()
    var lpItem by remember { mutableStateOf<HomeItem?>(null) }

    // (v2.1.29 P1) No cancel-on-dispose: with AnimatedContent the
    // exiting List disposes ~180 ms later and could cancel a NEW
    // list load started by a fast Back. Token+identity guards in
    // the ViewModel already discard late list replies.

    Column(modifier = Modifier.fillMaxSize().background(gradBgBrush(pal))) {
        BrowseHeader(pal = pal, title = list?.title ?: "", onBack = onBack)
        if (list != null) {
            // (CNC audit) Viewport promotion: visible blank
            // titles jump the enrichment queue on scroll.
            LaunchedEffect(gridState, list.items) {
                snapshotFlow {
                    gridState.layoutInfo.visibleItemsInfo.map { it.index }
                }.collect { indices ->
                    val visibleBlank = indices
                        .mapNotNull { list.items.getOrNull(it) }
                        .filter { it.title.isBlank() }
                    if (visibleBlank.isNotEmpty()) {
                        viewModel.prioritizeVisibleTitles(visibleBlank)
                    }
                }
            }
            // Sentinel: when the last item becomes visible, load the next page.
            LaunchedEffect(gridState, list.items.size) {
                snapshotFlow {
                    gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
                }.collectLatest { lastIndex ->
                    if (lastIndex != null && list.items.isNotEmpty() && lastIndex >= list.items.size - 7) {
                        viewModel.loadNextListPage()
                    }
                }
            }
            Box(modifier = Modifier.weight(1f)) {
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(sizes.columns),
                    state = gridState,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = sizes.sidePad, end = sizes.sidePad,
                        top = 8.dp, bottom = 24.dp,
                    ),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(11.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
                ) {
                    items(list.items, key = { it.id }, contentType = { "poster" }) { item ->
                        BrowseContentCard(
                            pal = pal, sizes = sizes, item = item,
                            showTitle = state.bottomTitles, isTv = isTv,
                            onClick = { viewModel.navigateTo(BrowseDestination.Details(item)) },
                            onLongClick = { lpItem = item },
                            // (v2.1.27 Fix 6) "What posters show" + "Title max length".
                            showYear = state.posterShowYear,
                            showRating = state.posterShowRating,
                            titleMaxChars = state.titleMaxChars,
                        )
                    }
                    if (list.items.isEmpty() && list.loading) {
                        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                            StatusLine(pal, BrowseStrings.LOADING)
                        }
                    }
                    if (list.items.isEmpty() && !list.loading) {
                        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                            StatusLine(pal, BrowseStrings.listNone(viewModel.isBengali()))
                        }
                    }
                    if (list.error != null || list.exhausted || (list.kind != "series" && list.kind != "movies" && list.kind != "cw")) {
                        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                            ListFooter(pal, list) {
                                // Footer tap is the manual Retry:
                                // exact failed page (page 1 too).
                                if (list.error != null) viewModel.retryListPage()
                                else viewModel.loadNextListPage()
                            }
                        }
                    }
                }
            }
        } else if (state.list == null) {
            StatusLine(pal, BrowseStrings.LOADING)
        }
    }

    lpItem?.let { item ->
        val inLibrary = state.library.entries.any { it.url == item.url && it.providerName == item.providerName }
        // (v2.1.23 Fix 13) One history lookup, shared by the CW card and
        // the Start-from-beginning / Remove actions below.
        val hist = state.library.history.firstOrNull { "cw-${it.base}" == item.id }
        LongPressMenu(
            pal = pal,
            item = item,
            cw = hist?.let {
                CwEntry(
                    base = it.base, title = it.title, url = it.url,
                    providerName = it.providerName, poster = it.poster,
                    posSec = it.posSec, durSec = it.durSec, ep = it.ep,
                    updatedAt = it.updatedAt,
                )
            },
            inLibrary = inLibrary,
            onDismiss = { lpItem = null },
            onDetails = { lpItem = null; viewModel.navigateTo(BrowseDestination.Details(item)) },
            onPlay = { lpItem = null; viewModel.playItem(item) },
            onPlayExternal = { lpItem = null; viewModel.playItem(item, forceExternal = true) },
            onPlayFromBeginning = if (hist != null) {
                { lpItem = null; viewModel.playFromBeginning(hist) }
            } else null,
            onMarkWatched = {
                lpItem = null
                viewModel.markWatchedItem(item)
            },
            onLibraryToggle = {
                lpItem = null
                val entry = state.library.entries.firstOrNull {
                    it.url == item.url && it.providerName == item.providerName
                }
                if (entry != null) viewModel.toggleLibraryMembership(entry)
                else viewModel.addToLibraryAsPlanToWatch(item)
            },
            onRemove = if (hist != null) {
                { lpItem = null; viewModel.removeFromContinueWatching(hist) }
            } else null,
        )
    }
}
