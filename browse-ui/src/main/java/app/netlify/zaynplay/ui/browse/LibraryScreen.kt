package app.netlify.zaynplay.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.HomeItem
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynGlyphIcon
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynTiles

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
    Column(modifier = Modifier.fillMaxSize().background(gradBgBrush(pal)).statusBarsPadding()) {
        // (v2.1.22) Preview `.pg-h` / `.pg-sub`: page title 22px/800 +
        // subtitle 13px muted, no header bar (the preview's Library
        // phone has none; system Back / the dock navigate away).
        // (v2.1.23 Fix 19) The subtitle follows the selected language
        // (was hardcoded Bengali); the preview's English subtitle text
        // itself is NOT used — the note is the native one, translated.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 14.dp),
        ) {
            ZaynIconTile(ZaynGlyph.LIBRARY, ZaynTiles.profiles, size = 40.dp)
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = BrowseStrings.libraryTitle(bn),
                    style = gradHeadingStyle(pal, 22.sp, FontWeight.ExtraBold),
                )
                Text(
                    text = BrowseStrings.libraryNote(bn),
                    color = pal.ink2, fontSize = 13.sp,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // (v2.1.29 P7) Chip row scrolls instead of overflowing.
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (key in filters) {
                FilterChip(pal, BrowseStrings.libFilterLabel(key, bn), lib.filter == key) { viewModel.setLibraryFilter(key) }
            }
        }
        LazyVerticalGrid(
            columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(sizes.columns),
            state = gridState,
            modifier = Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = sizes.sidePad, end = sizes.sidePad,
                top = 8.dp, bottom = 112.dp, // (v2.1.30) clear the floating pill nav
            ),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // (v2.1.29 Bug 21) Error rendered honestly with retry —
            // failure used to render as "library empty".
            if (lib.error != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        StatusLine(pal, lib.error)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(gradChipBrush(pal))
                                .clickable { viewModel.loadLibrary() }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            ZaynGlyphIcon(ZaynGlyph.UPDATE, ZaynTiles.update.first, size = 19.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = BrowseStrings.retry(bn),
                                color = pal.ink,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            } else if (lib.loading && filtered.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    StatusLine(pal, BrowseStrings.loading(bn))
                }
            } else if (filtered.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    StatusLine(pal, BrowseStrings.libEmpty(bn))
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
                    providerIconUrl = entry.providerIconUrl,
                    providerPluginName = entry.providerPluginName,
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
                        providers = state.providers,
                    )
                    if (entry.progressSec > 0) {
                        val progressText = buildString {
                            append(BrowseStrings.watchedLabel(bn))
                            if (entry.progressEp.isNotBlank()) append(" • ${entry.progressEp}")
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 3.dp).width(sizes.cardW),
                        ) {
                            ZaynGlyphIcon(ZaynGlyph.EYE, ZaynTiles.update.first, size = 13.dp)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = progressText,
                                color = pal.ink2,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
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
            providerIconUrl = entry.providerIconUrl,
            providerPluginName = entry.providerPluginName,
        )
        LongPressMenu(
            pal = pal,
            item = item,
            cw = null,
            inLibrary = true,
            onDismiss = { lpEntry = null },
            onDetails = { lpEntry = null; viewModel.navigateTo(BrowseDestination.Details(item)) },
            onPlay = { lpEntry = null; viewModel.playItem(item) },
            onPlayExternal = { lpEntry = null; viewModel.playItem(item, forceExternal = true) },
            onPlayFromBeginning = null,
            onMarkWatched = { lpEntry = null; viewModel.markWatched(entry) },
            onLibraryToggle = { lpEntry = null; viewModel.toggleLibraryMembership(entry) },
            onRemove = null,
        )
    }
}
