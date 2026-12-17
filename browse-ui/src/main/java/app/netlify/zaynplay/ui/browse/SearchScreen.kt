package app.netlify.zaynplay.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.HomeFilter
import app.netlify.zaynplay.ui.home.HomeItem
import app.netlify.zaynplay.ui.home.GlassWallpaper
import app.netlify.zaynplay.ui.home.glassRimBrush
import app.netlify.zaynplay.ui.home.glassSheetBrush
import app.netlify.zaynplay.ui.home.glassSurface
import app.netlify.zaynplay.ui.home.inkSurface
import app.netlify.zaynplay.ui.home.GlassIcon
import app.netlify.zaynplay.ui.home.GlassIconKind

/**
 * (Phase 2 native Browse) Search — global `scr-search` + provider `scr-psearch`
 * in one file (audit §3). Two destinations, one matcher/debounce/result card.
 *
 * Rules carried over: 300 ms dual debounce, separate cancel scopes + tokens
 * per scope (starting one never kills the other), token + input + provider
 * guards, engine items NOT smart-match filtered, local titles merged from
 * the title store and smart-match filtered, OFF-provider results dropped
 * (global only), honest partial/failure status (never "nothing found" on a
 * timeout), Popular Searches = first 4 provider names (Q8: NO new history
 * store), genre chips hidden + searchGenre stays 'all' (Q1), no paging UI.
 */
@Composable
fun SearchScreen(
    pal: BrowsePalette,
    sizes: BrowseSizes,
    isTv: Boolean,
    viewModel: BrowseViewModel,
    providerScope: Boolean,
    onBack: () -> Unit,
) {
    val fullState by viewModel.uiState.collectAsState()
    val state = if (providerScope) fullState.psearch else fullState.search
    val provider = viewModel.selectedProvider()
    // (v2.1.23 Fix 19) Selected language: English -> English texts,
    // Bengali -> Bengali texts; other languages fall back to English.
    val bn = viewModel.isBengali()
    val gridState = rememberLazyGridState()
    var lpItem by remember { mutableStateOf<HomeItem?>(null) }

    // (v2.1.23 Fix 6, refined: Home-aligned) Edge-to-edge: the root
    // Column starts at y=0, so the search pill needs
    // statusBarsPadding() AND its own top padding is 10dp (was
    // 14dp) — the pill then starts at statusBar + 10dp, exactly
    // Home's AppBar top (HomeScreen AppBar: statusBarsPadding +
    // top 10dp).
    Box(modifier = Modifier.fillMaxSize()) {
    GlassWallpaper()
    Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
        // (TEST Liquid Glass v6) Large title 30sp bold tight +
        // subtitle 13.5 muted (the real search-scope note).
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
            Text(
                text = if (providerScope) {
                    provider?.name?.takeIf { it.isNotBlank() } ?: BrowseStrings.SEARCH_TITLE
                } else {
                    BrowseStrings.SEARCH_TITLE
                },
                color = pal.ink, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp, lineHeight = 34.sp,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                text = if (providerScope) {
                    provider?.mainUrl?.takeIf { it.isNotBlank() }
                        ?: provider?.parent?.takeIf { it.isNotBlank() }
                        ?: BrowseStrings.psearchHint(bn)
                } else {
                    BrowseStrings.searchNote(bn)
                },
                color = pal.ink2, fontSize = 13.5.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        // (v2.1.22) No header bar — the preview's Search phone starts
        // with the search pill itself. System Back / the dock still
        // navigate away. Placeholder: 'Search in <provider>…' when a
        // provider is selected (preview tab context), else the
        // global hint.
        // (v2.1.23 Fix 7) Search pill EXACTLY like Home's
        // SearchButton (HomeScreen.kt): same Box (fillMaxWidth,
        // 16/16 outer padding, clip 999, panel bg, 1dp lineStrong
        // border, inner padding h14/v11) and same Row (18dp icon +
        // 8dp spacer + 14sp text). Top stays 10dp per the Fix 6
        // Home-alignment rule (this pill IS the page's first
        // element; Home's own 14dp sits below its AppBar). One code
        // path covers global Search AND Provider Search — only the
        // state + hint differ. BasicTextField, NOT M3 TextField: M3
        // enforces a 56dp min height + its own content padding, so
        // it can never be Home's ~42dp pill; BasicTextField types
        // exactly the same (value / onValueChange / singleLine /
        // cursor) with Home's layout. Still a working text field —
        // typing, cursor and keyboard are unchanged.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        BasicTextField(
            value = state.query,
            onValueChange = { viewModel.onSearchQueryChanged(it, providerScope) },
            singleLine = true,
            textStyle = TextStyle(color = pal.ink, fontSize = 15.sp),
            cursorBrush = SolidColor(pal.gradient1),
            decorationBox = { innerTextField ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxHeight()) {
                    SmokyBrowseIcon(SmokyBrowseIconKind.SEARCH, pal.ink2, size = 19.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (state.query.isEmpty()) {
                            Text(
                                // (v2.1.23 Fix 19) Global search always
                                // shows the GLOBAL hint — the old code
                                // showed "Search in <provider>…" here
                                // whenever a provider was selected, which
                                // is provider-search wording, not global.
                                text = if (providerScope) BrowseStrings.psearchHint(bn) else BrowseStrings.searchHint(bn),
                                color = pal.ink2,
                                fontSize = 15.sp,
                            )
                        }
                        innerTextField()
                    }
                    // (v2.1.29 Bug 36) Clear-query button.
                    if (state.query.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(pal.ink.copy(alpha = 0.10f))
                                .clickable { viewModel.onSearchQueryChanged("", providerScope) },
                            contentAlignment = Alignment.Center,
                        ) {
                            GlassIcon(GlassIconKind.X, pal.ink2, size = 11.dp)
                        }
                    }
                }
            },
            modifier = Modifier
                .weight(1f)
                .height(44.dp)
                .glassSurface(RoundedCornerShape(999.dp), elevation = 14.dp)
                .padding(horizontal = 16.dp),
        )
        // (v2.1.37) Filter button beside the search bar — GLOBAL
        // Search tab only (all providers). Provider search keeps
        // no filter: selected-provider scope is unchanged.
        if (!providerScope) {
            Spacer(modifier = Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .height(44.dp)
                    .then(
                        if (state.filter.isActive) Modifier.inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                        else Modifier.glassSurface(RoundedCornerShape(999.dp), elevation = 14.dp),
                    )
                    .clickable { viewModel.setSearchFilterVisible(true) }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassIcon(
                        GlassIconKind.SLIDERS,
                        if (state.filter.isActive) pal.onInk else pal.ink,
                        size = 17.dp,
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = BrowseStrings.filterLabel(bn),
                        color = if (state.filter.isActive) pal.onInk else pal.ink,
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    )
                    if (state.filter.isActive) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(pal.onInk),
                        )
                    }
                }
            }
        }
        }
        // (v2.1.37) Active filter chips (global scope).
        if (!providerScope && state.filter.isActive) {
            SearchActiveFilterChips(pal, state, viewModel, bn)
        }
        Spacer(modifier = Modifier.height(6.dp))
        // (TEST Liquid Glass v6) Scope cross-link: 12.5 accent
        // semibold. Scoping itself is unchanged.
        if (!providerScope) {
            if (provider != null) {
                Text(
                    text = BrowseStrings.crossToProvider(provider.name, bn),
                    color = pal.gradient1,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clickable { viewModel.switchRoot(BrowseDestination.ProviderSearch) },
                )
            }
        } else {
            Text(
                text = BrowseStrings.crossToGlobal(bn),
                color = pal.gradient1,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clickable { viewModel.switchRoot(BrowseDestination.Search) },
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            BrowseGrid(
                pal = pal,
                sizes = sizes,
                items = state.results,
                showTitle = fullState.bottomTitles,
                isTv = isTv,
                gridState = gridState,
                onOpen = {
                    // (v2.1.29) Recent searches record on result tap only.
                    viewModel.recordRecentSearch(state.query)
                    viewModel.navigateTo(BrowseDestination.Details(it))
                },
                onLongPress = { lpItem = it },
                showProvider = true,
                // (v2.1.27 Fix 6) "What posters show" + "Title max length".
                showYear = fullState.posterShowYear,
                showRating = fullState.posterShowRating,
                titleMaxChars = fullState.titleMaxChars,
                header = {
                    Column {
                        if (state.query.isBlank() && !state.filter.isActive) {
                            Text(
                                text = BrowseStrings.browseAll(bn),
                                color = pal.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.4).sp,
                                modifier = Modifier.padding(vertical = 6.dp),
                            )
                        }
                        // (v2.1.29 Bug 36) Loading state rendered — a
                        // slow search no longer looks like "no results".
                        if (state.loading) {
                            StatusLine(pal, BrowseStrings.loading(bn))
                        }
                        if (state.status != null) {
                            StatusLine(pal, state.status)
                        }
                        // (v2.1.29) Recent searches on empty query, both
                        // scopes; chip tap reuses the query text in the
                        // CURRENT scope only (scoping untouched).
                        if (state.query.isBlank() && !state.filter.isActive && fullState.searchHistory.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
                            ) {
                                Text(
                                    text = BrowseStrings.recentSearches(bn),
                                    color = pal.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.4).sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = BrowseStrings.clear(bn),
                                    color = pal.gradient1,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { viewModel.clearRecentSearches() }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            ) {
                                for (q in fullState.searchHistory) {
                                    FilterChip(pal, q, false) {
                                        viewModel.onSearchQueryChanged(q, providerScope)
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                        if (state.noResult && (state.query.isNotBlank() || state.filter.isActive)) {
                            GlassEmptyState(
                                pal,
                                when {
                                    providerScope -> BrowseStrings.psearchNone(bn)
                                    state.filter.isActive -> BrowseStrings.filterNone(bn)
                                    else -> BrowseStrings.noResult(bn)
                                },
                                modifier = Modifier.padding(top = 10.dp),
                            )
                        }
                        if (state.query.isBlank() && !state.filter.isActive && state.popular.isNotEmpty() && !providerScope) {
                            Text(
                                text = BrowseStrings.popularSearches(bn),
                                color = pal.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.4).sp,
                                modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
                            )
                            // (v2.1.29 Bug 36/P7) Chips scroll, never overflow.
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            ) {
                                for (name in state.popular) {
                                    FilterChip(pal, name, false) { viewModel.openPopularSearch(name) }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                },
            )
        }
    }
    }

    // (v2.1.37) Search-tab Filter panel (all providers).
    if (!providerScope && state.showFilter) {
        SearchFilterPanel(pal, state, viewModel, bn)
    }

    lpItem?.let { item ->
        val inLibrary = viewModel.isPlanToWatch(item) ||
            fullState.library.entries.any { it.url == item.url && it.providerName == item.providerName }
        LongPressMenu(
            pal = pal,
            item = item,
            cw = null,
            inLibrary = inLibrary,
            onDismiss = { lpItem = null },
            onDetails = { lpItem = null; viewModel.navigateTo(BrowseDestination.Details(item)) },
            onPlay = { lpItem = null; viewModel.playItem(item) },
            onPlayFromBeginning = null,
            onMarkWatched = {
                lpItem = null
                viewModel.markWatchedItem(item)
            },
            onLibraryToggle = {
                lpItem = null
                val entry = fullState.library.entries.firstOrNull {
                    it.url == item.url && it.providerName == item.providerName
                }
                if (entry != null) viewModel.toggleLibraryMembership(entry)
                else viewModel.addToLibraryAsPlanToWatch(item)
            },
            onRemove = null,
        )
    }
}


/** (v2.1.37) Active Search-filter chips under the search bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchActiveFilterChips(
    pal: BrowsePalette,
    state: SearchUiState,
    viewModel: BrowseViewModel,
    bn: Boolean,
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((facet, label) in state.filter.activeLabels()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .heightIn(min = 34.dp)
                    .inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                    .clickable { viewModel.clearSearchFilterFacet(facet) }
                    .padding(start = 14.dp, end = 11.dp, top = 7.dp, bottom = 7.dp),
            ) {
                Text(text = label, color = pal.onInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.width(6.dp))
                GlassIcon(GlassIconKind.X, pal.onInk, size = 12.dp)
            }
        }
        Text(
            text = BrowseStrings.clearAll(bn),
            color = pal.ink2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .heightIn(min = 34.dp)
                .glassSurface(RoundedCornerShape(999.dp), elevation = 8.dp)
                .clickable { viewModel.clearSearchFilter() }
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/** (v2.1.37) Search-tab Filter panel — same options/design as the
 * Home Filter panel, but it searches ALL providers' entire
 * content. B&W Dark/Light via the palette (selected = gradient1
 * fill + onGradient text: white-on-black Dark, black-on-white
 * Light). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchFilterPanel(
    pal: BrowsePalette,
    state: SearchUiState,
    viewModel: BrowseViewModel,
    bn: Boolean,
) {
    var draft by remember(state.filter) { mutableStateOf(state.filter) }
    Dialog(
        onDismissRequest = { viewModel.setSearchFilterVisible(false) },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 24.dp)
                .clip(RoundedCornerShape(38.dp))
                .background(glassSheetBrush(), RoundedCornerShape(38.dp))
                .border(1.dp, glassRimBrush(), RoundedCornerShape(38.dp)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                GlassGrabber(modifier = Modifier.align(Alignment.CenterHorizontally))
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = BrowseStrings.filterLabel(bn),
                    color = pal.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = BrowseStrings.filterAllProviders(bn),
                    color = pal.ink2, fontSize = 13.5.sp,
                )
                SearchFilterGroup(
                    pal, "Type",
                    listOf("All", "Movie", "Web Series", "Video", "Anime", "Live TV", "18+"),
                    selected = draft.type.ifBlank { "All" },
                ) { draft = draft.copy(type = if (it == "All") "" else it) }
                SearchFilterGroup(
                    pal, "Genre",
                    listOf(
                        "All", "Action", "Adventure", "Animation", "Biography", "Comedy",
                        "Crime", "Documentary", "Drama", "Family", "Fantasy", "History",
                        "Horror", "International", "Music", "Mystery", "Romance", "Sci-Fi",
                        "Sport", "Suspense", "Thriller", "War", "Western",
                    ),
                    selected = draft.genre.ifBlank { "All" },
                ) { draft = draft.copy(genre = if (it == "All") "" else it) }
                SearchFilterGroup(
                    pal, "Year",
                    listOf("All", "2026", "2025", "2024", "2023", "2022", "Older"),
                    selected = draft.year.ifBlank { "All" },
                ) { draft = draft.copy(year = if (it == "All") "" else it) }
                SearchFilterGroup(
                    pal, "Language",
                    listOf(
                        "All", "Hindi", "Bengali", "English", "Tamil", "Telugu",
                        "Malayalam", "Kannada", "Punjabi", "Korean", "Japanese",
                    ),
                    selected = draft.language.ifBlank { "All" },
                ) { draft = draft.copy(language = if (it == "All") "" else it) }
                SearchFilterGroup(
                    pal, "Quality",
                    listOf("All", "4K", "1080p", "720p"),
                    selected = draft.quality.ifBlank { "All" },
                ) { draft = draft.copy(quality = if (it == "All") "" else it) }
                SearchFilterGroup(
                    pal, "Rating",
                    listOf("All", "6+", "7+", "8+", "9+"),
                    selected = if (draft.ratingMin.isBlank()) "All" else draft.ratingMin + "+",
                ) { draft = draft.copy(ratingMin = if (it == "All") "" else it.removeSuffix("+")) }
                SearchFilterGroup(
                    pal, "Sort",
                    listOf("Latest", "Rating", "A-Z"),
                    selected = draft.sort,
                ) { draft = draft.copy(sort = it) }
                Spacer(modifier = Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .glassSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                            .clickable { draft = HomeFilter() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = BrowseStrings.clearAll(bn),
                            color = pal.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .weight(1.4f)
                            .height(52.dp)
                            .inkSurface(RoundedCornerShape(999.dp), elevation = 12.dp)
                            .clickable { viewModel.applySearchFilter(draft) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = BrowseStrings.showResults(bn),
                            color = pal.onInk, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchFilterGroup(
    pal: BrowsePalette,
    title: String,
    options: List<String>,
    selected: String,
    onPick: (String) -> Unit,
) {
    Spacer(modifier = Modifier.height(16.dp))
    Text(text = title, color = pal.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    Spacer(modifier = Modifier.height(9.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (option in options) {
            val on = option == selected
            Text(
                text = option,
                color = if (on) pal.onInk else pal.ink2,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .heightIn(min = 34.dp)
                    .then(
                        if (on) Modifier.inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                        else Modifier.glassSurface(RoundedCornerShape(999.dp), elevation = 8.dp),
                    )
                    .clickable { onPick(option) }
                    .padding(horizontal = 15.dp, vertical = 8.dp),
            )
        }
    }
}
