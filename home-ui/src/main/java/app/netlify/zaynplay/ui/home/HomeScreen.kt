package app.netlify.zaynplay.ui.home

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.isSystemInDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * (Phase 1 native Home) Compose Home screen.
 *
 * Visual tokens from HOME-SCREEN-INVENTORY.md §5 (exact): dark cinematic
 * background, accent gradient #e8261c → #ff7a1a, logo gradient
 * #ff5147 → #b3000c, panel #14161d / panel-2 #1d2029, line #262a35,
 * ink #f4f6f9, ink-2 #9aa5b5, gold #e1b101. Card 112×158 dp, radius 13 dp;
 * hero radius 20 dp. Phone/tablet/TV sizes per inventory §5.4.
 *
 * Gaps vs the WebView Home, documented in MIGRATION-PLAN.md §10: strings
 * are English-only (no i18n dictionaries ported yet); fonts are system
 * sans (Hind Siliguri/Montserrat/Sora are WebView Google Fonts); no
 * long-press menus, no picker filter chips, no reduced-motion gate on
 * hero rotation; TV focus uses Compose default traversal, not the JS
 * spatial scorer. (Stabilization: update banner + avatar photo added.)
 */

data class HomePalette(
    val bg: Color,
    val panel: Color,
    val panel2: Color,
    val line: Color,
    val ink: Color,
    val ink2: Color,
    val cardBorder: Color,
    val dockBg: Color,
    // (v2.1.30) Near-opaque sheet surface for overlays that float
    // over posters (provider picker): panel is 6%-white glass,
    // fine in-flow over the mesh but unreadable as a sheet —
    // content showed straight through the provider names.
    // sheetBg keeps the glass feel at the player popups' ~94%
    // opacity (Smoky Noir #12121A dark / white light): text fully
    // readable, only a hint of the posters behind.
    val sheetBg: Color,
    // (v2.1.22) Preview gradient pair (#ff2d20 -> #ff7a18) + amber
    // accent (#fb923c) + search-pill border (white .18) + inactive
    // hero dot — dark values are the preview's; light values keep
    // the v2.1.21 look (the preview is dark-only).
    val gradient1: Color,
    val gradient2: Color,
    val amber: Color,
    val seeAll: Color,
    val lineStrong: Color,
    val dotInactive: Color,
    // (v2.1.30 B&W) Text/icon colour ON the gradient (white pill in
    // dark -> black; black pill in light -> white).
    val onGradient: Color,
)

// (v2.4.4) Home design 1 "Balanced Premium" (owner pick
// 2026-12-18 from the 10-design Home preview): preview base
// tokens verbatim — 16dp side pad, pill search/filter/nav,
// 42dp header, 53dp provider tiles, 16:9 Edge Fade hero,
// 48dp Watch radius 15, poster radius 15, inverted active nav.
// (v2.1.22) Dark is now Smoky Noir (see SmokyNoir.kt): glass panels
// rgba(255,255,255,.06) on the ember mesh (bg Transparent — the mesh
// is drawn behind), ink #f5f5f4, muted #b8b8c4, line .14.
private val DarkPalette = HomePalette(
    bg = Color(0xFF000000),
    panel = Color(0xFF141419),
    panel2 = Color(0xFF1C1C22),
    line = Color(0xFF26262F),
    ink = Color(0xFFFFFFFF),
    ink2 = Color(0xFFA8A8B4),
    cardBorder = Color(0xFF26262F),
    dockBg = Color(0xFF141419),
    sheetBg = Color(0xFF141419),
    gradient1 = Color(0xFFFFFFFF),
    gradient2 = Color.White,
    amber = Color(0xFFFFFFFF),
    seeAll = Color(0xFFFFFFFF),
    lineStrong = Color(0xFF26262F),
    dotInactive = Color(0xFF1C1C22),
    onGradient = Color(0xFF000000),
)

private val LightPalette = HomePalette(
    bg = Color(0xFFFFFFFF),
    panel = Color(0xFFF3F3F7),
    panel2 = Color(0xFFECECF1),
    line = Color(0xFFE3E3EA),
    ink = Color(0xFF121218),
    ink2 = Color(0xFF5D5D68),
    cardBorder = Color(0xFFE3E3EA),
    dockBg = Color.White,
    sheetBg = Color(0xFFFFFFFF),
    gradient1 = Color(0xFF121218),
    gradient2 = Color(0xFF121218),
    amber = Color(0xFF121218),
    seeAll = Color(0xFF121218),
    lineStrong = Color(0xFFE3E3EA),
    dotInactive = Color(0xFFECECF1),
    onGradient = Color(0xFFFFFFFF),
)

private val Accent = Color(0xFFFFFFFF) // (v2.1.30 B&W) white badge/check over posters
private val Accent2 = Color(0xFFDEDEE4)
// (Gradient Look) Provider tiles use gradTileBrush(pal).
private val Gold = Color(0xFFA3A3A3) // (v2.1.25 full-app audit) Smoky star gold; was #E1B101.

private fun mmss(totalSec: Int): String {
    // (v2.1.29 Bug 38) Past one hour: h:mm:ss, never "90:00".
    val s = totalSec % 60
    if (totalSec >= 3600) return "%d:%02d:%02d".format(totalSec / 3600, totalSec % 3600 / 60, s)
    return "%d:%02d".format(totalSec / 60, s)
}

private class FormSizes(
    val sidePad: Dp,
    val heroH: Dp,
    val cardW: Dp,
    val posterH: Dp,
    val railGap: Dp,
)

private fun sizesFor(form: String): FormSizes = when (form) {
    "tablet" -> FormSizes(22.dp, 288.dp, 128.dp, 181.dp, 13.dp)
    "tv" -> FormSizes(30.dp, 264.dp, 158.dp, 224.dp, 16.dp)
    else -> FormSizes(16.dp, 238.dp, 115.dp, 161.dp, 11.dp)
}

@Composable
fun HomeScreen(viewModel: HomeViewModel) {
    val state by viewModel.uiState.collectAsState()
    val dark = isSystemInDarkTheme()
    val pal = if (dark) DarkPalette else LightPalette
    val isTv = viewModel.formFactor == "tv"
    val sizes = sizesFor(viewModel.formFactor)
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val triggerPx = with(density) { 64.dp.toPx() }
    val maxPullPx = with(density) { 110.dp.toPx() }
    // D11: PTR state as State objects so the indicator can be its own composable.
    val pullPxState = remember { mutableStateOf(0f) }
    val ptrTriggeredState = remember { mutableStateOf(false) }
    val heroFocusRequester = remember { FocusRequester() }

    // Hero auto-rotation: 5 s. (v2.1.29 Bug 23) Gated on Home
    // actually being shown: all module hosts stay composed, so the
    // old loop advanced the hero behind Settings/player. LocalView
    // isShown is false while another module covers Home.
    val heroCount = state.heroItems.size
    val homeView = LocalView.current
    LaunchedEffect(heroCount, state.selectedKey) {
        while (heroCount > 1) {
            delay(5000)
            if (homeView.isShown) viewModel.heroNext()
        }
    }
    // (v2.1.38 perf) Prefetch hero + first-rail posters as soon as
    // the feed paints, so cards below the fold are already cached
    // when scrolled to (owner: photos load slowly). Keyed on the
    // selected provider + first poster, so enrichment republishes
    // do not re-trigger it; PosterLoader dedupes in-flight loads.
    val prefetchContext = androidx.compose.ui.platform.LocalContext.current
    // (v2.1.74) Key includes rail count so partial-section arrivals
    // re-stage the newly arrived rails (PosterLoader dedupes what
    // is already cached/in flight).
    // (v2.1.80) Warm every provider icon the moment the provider
    // list lands (local cache list at cold start), on the priority
    // lane, so tabs paint with real icons instead of arriving one
    // by one behind the poster rails.
    val iconPrefetchKey = state.providers.joinToString(",") { it.key }
    LaunchedEffect(iconPrefetchKey) {
        if (state.providers.isEmpty()) return@LaunchedEffect
        val entries = state.providers.mapNotNull { provider ->
            providerIconPrefetchUrl(provider.name, provider.pluginName, provider.iconUrl)
                ?.let { it to emptyMap<String, String>() }
        }.distinctBy { it.first }
        if (entries.isNotEmpty()) {
            PosterLoader.prefetch(prefetchContext, entries, maxPx = 192, priority = true)
        }
    }
    val prefetchKey = state.selectedKey + "|" + state.feedKey + "|" +
        (state.heroItems.firstOrNull()?.poster ?: "") + "|" +
        state.dynamicSections.size
    LaunchedEffect(prefetchKey) {
        if (state.heroItems.isEmpty()) return@LaunchedEffect
        // (v2.1.42 perf) Hero posters prefetch at the hero's real
        // 1200px decode size (the old card-size prefetch never
        // warmed the hero bitmap and only stole bandwidth), cards
        // at card size, both with their poster headers.
        PosterLoader.prefetch(
            prefetchContext,
            state.heroItems.map { it.poster to it.posterHeaders }
                .filter { it.first.isNotBlank() }.distinctBy { it.first },
            maxPx = 1200,
        )
        // (v2.1.74) ALL rails staged, nearest first: the old pass
        // warmed only 4 rails x 8, so every deeper rail still
        // painted blank posters on scroll. Batches of one rail
        // (max 12 cards) with a short gap, parking while Home is
        // covered, so visible posters always win the network.
        val rails: List<List<Pair<String, Map<String, String>>>> = buildList {
            if (state.dynamicSections.isNotEmpty()) {
                for (sec in state.dynamicSections.take(2)) { // (v2.1.90) near rails only
                    add(sec.items.take(8).map { it.poster to it.posterHeaders })
                }
            } else {
                add(state.trending.take(12).map { it.poster to it.posterHeaders })
                add(state.series.take(12).map { it.poster to it.posterHeaders })
                add(state.movies.take(12).map { it.poster to it.posterHeaders })
            }
            add(state.byw.take(12).map { it.poster to it.posterHeaders })
            add(state.cw.take(12).map { it.poster to emptyMap() })
        }
        val seen = mutableSetOf<String>()
        for ((index, rail) in rails.withIndex()) {
            if (index > 0) delay(350L)
            var parkedMs = 0L
            while (!homeView.isShown && parkedMs < 30_000L) {
                delay(500L)
                parkedMs += 500L
            }
            if (!homeView.isShown) return@LaunchedEffect
            val batch = rail.filter { it.first.isNotBlank() && seen.add(it.first) }
            if (batch.isNotEmpty()) PosterLoader.prefetch(prefetchContext, batch)
        }
    }
    // TV: initial focus on the hero Play action once the feed arrives.
    val feedReady = heroCount > 0
    LaunchedEffect(feedReady, isTv) {
        if (isTv && feedReady && homeView.isShown) heroFocusRequester.requestFocus()
    }

    // (v2.1.29 Bug 23) The connection is remembered once; reading
    // state.refreshing inside it captured the FIRST composition's
    // value forever, so PTR could re-trigger during a refresh.
    val refreshingState = rememberUpdatedState(state.refreshing)
    val ptrConnection = remember(listState, triggerPx, maxPullPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                if (available.y > 0 && atTop && !refreshingState.value) {
                    pullPxState.value = (pullPxState.value + available.y).coerceIn(0f, maxPullPx)
                    if (pullPxState.value >= triggerPx && !ptrTriggeredState.value) {
                        ptrTriggeredState.value = true
                        viewModel.refreshFeed()
                    }
                    return Offset(0f, available.y)
                }
                if (available.y < 0 && pullPxState.value > 0f) {
                    val consumed = -minOf(-available.y, pullPxState.value)
                    pullPxState.value = (pullPxState.value + available.y).coerceAtLeast(0f)
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                pullPxState.value = 0f
                ptrTriggeredState.value = false
                return Velocity.Zero
            }
        }
    }

    // (v2.1.22) Smoky mesh behind Home in dark mode (the preview's
    // ember mesh); pal.bg is Transparent in dark so it shows through.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(gradBgBrush(pal)),
    ) {
        SmokyHomeMeshBackground(dark)
        // (v2.1.30) Reference floating pill nav (owner, 2026-12-16,
        // supersedes the Column-flow double-layer structure): the
        // feed fills the WHOLE screen and scrolls behind/under the
        // floating glass pill to the bottom edge — no black band.
        // Bottom content padding lets the last rail scroll clear of
        // the pill.
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(ptrConnection),
            contentPadding = PaddingValues(bottom = if (isTv) 34.dp else 112.dp),
        ) {
            if (isTv) {
                item { TvNav(pal, state, viewModel) }
            } else {
                item {
                    AppBar(pal, state, viewModel)
                }
                item {
                    SearchButton(pal, state, viewModel)
                }
            }
            item {
                ProviderTabs(pal, state, viewModel, isTv)
            }
            // (v2.1.35) Active filter chips (✕ clears one facet).
            if (state.appliedFilter.isActive) {
                item { ActiveFilterChips(pal, state, viewModel) }
            }
            // L6: update banner (arm `appUpdateCheck`) above the hero.
            if (state.updateAvailable) {
                item {
                    UpdateBanner(pal, state.updateVersion, viewModel)
                }
            }

            // Pull-to-refresh indicator space is drawn as an overlay below;
            // the list itself starts with the hero / skeleton / empty / error.
            when {
                state.emptyNoProvider && !state.providersLoading -> {
                    item { EmptyState(pal, viewModel) }
                }
                state.feedError != null && state.heroItems.isEmpty() && state.dynamicSections.isEmpty() -> {
                    item { ErrorState(pal, state.feedError!!, viewModel) }
                }
                state.heroItems.isEmpty() && state.feedLoading -> {
                    item { SkeletonHero(pal, sizes) }
                    item { SkeletonRail(pal, sizes, "Trending") }
                    item { SkeletonRail(pal, sizes, "Series") }
                    item { SkeletonRail(pal, sizes, "Movies") }
                }
                else -> {
                    if (state.heroItems.isNotEmpty()) {
                        item {
                            Hero(
                                pal = pal,
                                sizes = sizes,
                                state = state,
                                viewModel = viewModel,
                                isTv = isTv,
                                focusRequester = heroFocusRequester,
                            )
                        }
                    }
                    // (v2.1.27 Fix 1) A failed provider switch shows an
                    // honest error + Try Again OVER the stale feed — the
                    // old small notice text had no retry and was easy to
                    // miss, so the tap looked like a no-op.
                    if (state.feedError != null) {
                        item {
                            FeedErrorBanner(pal, sizes, state.feedError!!, viewModel)
                        }
                    }
                    // Continue Watching (hidden when empty, JS buildCW).
                    if (state.rowCw && state.cw.isNotEmpty()) {
                        item {
                            RailHead(pal, sizes, "Continue Watching", onSeeAll = { viewModel.openSeeAll("cw") })
                        }
                        item {
                            CwRail(pal, sizes, state, viewModel, isTv)
                        }
                    }
                    if (state.dynamicSections.isNotEmpty()) {
                        // (v2.1.29 P7 + Bug 11) Stable key name+index;
                        // See All carries the section NAME, never the
                        // filtered-list index.
                        itemsIndexed(
                            state.dynamicSections,
                            key = { index, section -> "${section.name}|$index" },
                            contentType = { _, _ -> "section" },
                        ) { _, section ->
                            RailHead(pal, sizes, section.name, onSeeAll = { viewModel.openSeeAll("section|" + section.name) })
                            ContentRail(pal, sizes, section.items, state, viewModel, isTv, section = section)
                        }
                    } else {
                        // Fixed shells (only when there are no named sections).
                        if (state.rowTrend && state.trending.isNotEmpty()) {
                            item {
                                RailHead(pal, sizes, state.trendingLabel, onSeeAll = { viewModel.openSeeAll("trending") })
                            }
                            item {
                                ContentRail(pal, sizes, state.trending, state, viewModel, isTv)
                            }
                        }
                        if (state.series.isNotEmpty()) {
                            item {
                                RailHead(pal, sizes, "Series", onSeeAll = { viewModel.openSeeAll("series") })
                            }
                            item {
                                ContentRail(pal, sizes, state.series, state, viewModel, isTv)
                            }
                        }
                        if (state.movies.isNotEmpty()) {
                            item {
                                RailHead(pal, sizes, "Movies", onSeeAll = { viewModel.openSeeAll("movies") })
                            }
                            item {
                                ContentRail(pal, sizes, state.movies, state, viewModel, isTv)
                            }
                        }
                    }
                    // Because You Watched (hidden until populated, JS buildBYW).
                    if (state.byw.isNotEmpty()) {
                        item {
                            RailHead(pal, sizes, "Because you watched", onSeeAll = null)
                        }
                        item {
                            ContentRail(pal, sizes, state.byw, state, viewModel, isTv)
                        }
                    }
                }
            }
        }

        // (v2.2.4 owner) Status-bar overlap fix: edge-to-edge +
        // transparent bar let scrolled Home content slide under
        // the status icons (search bar / wordmark colliding with
        // clock/battery in his screenshots). An opaque theme strip
        // exactly the status-bar height sits over the list, so
        // content scrolls under a clean bar, never over the icons.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
                .background(if (pal.isDarkGrad) Color.Black else Color.White),
        )

        if (!isTv) {
            Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                SmokyHomeDock(pal, viewModel)
            }
        }

        // Pull-to-refresh indicator (JS .ptr-ind: glass ring + "Refreshing…").
        PtrIndicator(pullPxState, state.refreshing, pal)

        if (state.showPicker) {
            ProviderPickerSheet(pal, state, viewModel)
        }

        // (v2.1.35) Home Filter panel.
        if (state.showFilter) {
            HomeFilterPanel(pal, state, viewModel)
        }

        // (v2.1.33) Home long-press popup — compact, ON Home.
        state.lpItem?.let { item ->
            HomeLongPressPopup(pal, item, state.lpCw, viewModel)
        }
    }
}

/** D11: PTR indicator as its own composable — reads only the pull state, so
 * it recomposes alone instead of the whole HomeScreen on every pull pixel. */
@Composable
private fun BoxScope.PtrIndicator(pullPx: State<Float>, refreshing: Boolean, pal: HomePalette) {
    if (pullPx.value > 0f || refreshing) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 10.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(gradChipBrush(pal))
                .border(1.dp, pal.line, RoundedCornerShape(26.dp))
                .padding(horizontal = 14.dp, vertical = 9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ZaynIconTile(ZaynGlyph.UPDATE, ZaynTiles.update, size = 26.dp)
                Spacer(modifier = Modifier.width(9.dp))
                Text(
                    text = if (refreshing) "Refreshing…" else "Pull to refresh",
                    color = pal.ink,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/** L6: update banner — red gradient row, version text, "Update" pill → Settings. */
@Composable
private fun UpdateBanner(pal: HomePalette, version: String, viewModel: HomeViewModel) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 10.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(gradSelectedBrush(pal))
            .clickable { viewModel.openUpdater() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZaynIconTile(ZaynGlyph.UPDATE, ZaynTiles.update)
        Spacer(modifier = Modifier.width(11.dp))
        Text(
            text = if (version.isBlank()) "New update available" else "New update available — v$version",
            color = pal.onGradient,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "Update",
            color = pal.onGradient,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(pal.onGradient.copy(alpha = 0.12f))
                .padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}


/**
 * (v2.2.6 owner correction of v2.2.4) Under the ZAYN PLAY
 * wordmark, small: a glowing GREEN dot (active), then the
 * SELECTED PROVIDER's name — not the profile name. No provider
 * icon here (the search bar also names the selected provider).
 * No provider selected = no dot/name row.
 */
@Composable
private fun WordmarkWithProvider(pal: HomePalette, state: HomeUiState, fontSize: androidx.compose.ui.unit.TextUnit) {
    val providerName = state.providers.firstOrNull { it.key == state.selectedKey }?.name.orEmpty()
    // (v2.3.7 owner correction of v2.3.5) -9dp pulled the
    // provider row TOO close under the wordmark on the phone.
    // -6dp keeps a light, visible gap between ZAYN PLAY and
    // the green dot + provider name — close, never touching.
    Column(verticalArrangement = Arrangement.spacedBy((-6).dp)) {
        ZaynWordmark(fontSize = fontSize, darkBackground = pal.isDarkGrad)
        if (providerName.isNotBlank()) Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 1.dp),
        ) {
            // Glowing green dot: soft halo + bright core.
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(12.dp)) {
                Box(
                    modifier = Modifier.size(12.dp).clip(CircleShape)
                        .background(Color(0xFF22C55E).copy(alpha = 0.28f)),
                )
                Box(
                    modifier = Modifier.size(7.dp).clip(CircleShape)
                        .background(Color(0xFF22C55E)),
                )
            }
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = providerName,
                color = pal.ink2,
                fontSize = 12.5.sp,
                lineHeight = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 170.dp),
            )
        }
    }
}

@Composable
private fun AppBar(pal: HomePalette, state: HomeUiState, viewModel: HomeViewModel) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 0.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // (2026-12-18 owner pick) Design-28 logo mark first
            // in the Home corner. Outside stays transparent so it
            // matches the Dark/Light theme colour, but the play
            // triangle in the middle is opaque white like the
            // approved preview (v2.4.5) — it was transparent, so
            // on Dark Home it showed black. ZAYN PLAY stays
            // beside it.
            Image(
                painter = painterResource(app.netlify.zaynplay.homeui.R.drawable.ic_logo_home_dark),
                contentDescription = "Zayn Play logo",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(42.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            // (v2.1.58 owner pick) No background tile: ZAYN white,
            // PLAY in the teal -> blue gradient.
            // (v2.3.3 owner: wordmark a little bigger, not much)
            // 21sp -> 23sp; native text rendering, no quality loss.
            WordmarkWithProvider(pal, state, fontSize = 21.sp)
        }
        // L13: avatar photo if set, else the profile's first letter (WebView rule).
        AvatarPhoto(pal, state, viewModel)
    }
}

/** L13: avatar — photo (base64 data URL, decoded off the main thread) or letter. */
@Composable
private fun AvatarPhoto(pal: HomePalette, state: HomeUiState, viewModel: HomeViewModel) {
    val photoData = state.avatarPhoto
    var avatarBitmap by remember(photoData) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(photoData) {
        avatarBitmap = if (photoData.isNullOrBlank()) null else withContext(Dispatchers.Default) {
            PosterLoader.decodeDataUrlImage(photoData)
        }
    }
    // (Gradient Look) Conic gradient ring (preview .ava): outer
    // size 50dp — same as the Home logo box (owner 2026-12-16:
    // left logo and right profile boxes equal), 3dp ring.
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(pal.line)
            .clickable { viewModel.openProfile() }
            .padding(2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF0F766E), Color(0xFF134E4A)),
                        start = Offset.Zero, end = Offset.Infinite,
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = avatarBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Text(text = state.avatarLetter, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun TvNav(pal: HomePalette, state: HomeUiState, viewModel: HomeViewModel) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 30.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // (v2.1.62) Same design-28 logo mark as the phone
        // AppBar, at the same 50dp profile-picture size.
        Image(
            painter = painterResource(app.netlify.zaynplay.homeui.R.drawable.ic_logo_home_dark),
            contentDescription = "Zayn Play logo",
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(50.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        // (v2.3.3 owner) Same slight increase as the phone Home.
        WordmarkWithProvider(pal, state, fontSize = 21.sp)
        Spacer(modifier = Modifier.weight(1f))
        for ((label, route) in listOf("Home" to "home", "Search" to "search", "Library" to "library", "Settings" to "settings")) {
            val on = route == "home"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (on) gradSelectedBrush(pal) else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
                    .focusable()
                    .clickable { if (route != "home") viewModel.openDock(route) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                ZaynGlyphIcon(
                    when (route) {
                        "search" -> ZaynGlyph.SEARCH
                        "library" -> ZaynGlyph.LIBRARY
                        "settings" -> ZaynGlyph.SETTINGS
                        else -> ZaynGlyph.HOME
                    },
                    if (on) pal.onGradient else pal.ink2,
                    size = 16.dp,
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = label,
                    color = if (on) pal.onGradient else pal.ink2,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun SearchButton(pal: HomePalette, state: HomeUiState, viewModel: HomeViewModel) {
    val providerName = state.providers.firstOrNull { it.key == state.selectedKey }?.name
    val label = if (providerName.isNullOrBlank()) "Search…" else "Search in $providerName…"
    // (v2.1.22) Preview `.sch`: margin-top 14px, padding 11/14px,
    // radius 999px, card bg, border rgba(255,255,255,.18), muted 14px,
    // 18px magnifier (exact Feather icon, not the '⌕' glyph).
    // (v2.1.35) Filter button beside the search bar (owner preview);
    // a dot marks an active filter.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(999.dp))
                .background(gradCardBrush(pal))
                .border(1.dp, pal.lineStrong, RoundedCornerShape(999.dp))
                .clickable { viewModel.openSearch() }
                .padding(start = 5.dp, end = 15.dp, top = 5.dp, bottom = 5.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ZaynIconTile(ZaynGlyph.SEARCH, ZaynTiles.language, size = 38.dp)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = label, color = pal.ink2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.width(9.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (state.appliedFilter.isActive) gradSelectedBrush(pal) else gradChipBrush(pal))
                .border(
                    1.dp,
                    if (state.appliedFilter.isActive) Color.Transparent else pal.lineStrong,
                    RoundedCornerShape(999.dp),
                )
                .clickable { viewModel.setFilterVisible(true) }
                .padding(start = 5.dp, end = 16.dp, top = 5.dp, bottom = 5.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ZaynIconTile(ZaynGlyph.SLIDERS, ZaynTiles.media, size = 38.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Filter",
                    color = if (state.appliedFilter.isActive) pal.onGradient else pal.ink,
                    fontSize = 14.sp, fontWeight = FontWeight.ExtraBold,
                )
                if (state.appliedFilter.isActive) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(pal.onGradient),
                    )
                }
            }
        }
    }
}

/** (v2.1.35) Active filter chips under the provider tabs. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveFilterChips(pal: HomePalette, state: HomeUiState, viewModel: HomeViewModel) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((facet, label) in state.appliedFilter.activeLabels()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(gradSelectedBrush(pal))
                    .clickable { viewModel.clearFilterFacet(facet) }
                    .padding(start = 13.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
            ) {
                Text(text = label, color = pal.onGradient, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.width(6.dp))
                ZaynGlyphIcon(ZaynGlyph.X, pal.onGradient, size = 12.dp)
            }
        }
        Text(
            text = "Clear all",
            color = pal.ink2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(gradChipBrush(pal))
                .border(1.dp, pal.line, RoundedCornerShape(999.dp))
                .clickable { viewModel.clearFilter() }
                .padding(horizontal = 13.dp, vertical = 7.dp),
        )
    }
}

/** (v2.1.35) Home Filter panel — owner preview: Type / Genre /
 * Year / Language / Quality / Rating / Sort chips, Clear all +
 * Show results, search inside the selected provider only. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeFilterPanel(pal: HomePalette, state: HomeUiState, viewModel: HomeViewModel) {
    var draft by remember(state.appliedFilter) { mutableStateOf(state.appliedFilter) }
    val providerName = state.providers.firstOrNull { it.key == state.selectedKey }?.name ?: ""
    Dialog(
        onDismissRequest = { viewModel.setFilterVisible(false) },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 24.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(gradSheetBrush(pal))
                .border(1.dp, pal.line, RoundedCornerShape(26.dp)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ZaynIconTile(ZaynGlyph.SLIDERS, ZaynTiles.media)
                    Spacer(modifier = Modifier.width(11.dp))
                    Column {
                        Text(text = "Filter", style = gradHeadingStyle(pal, 20.sp, FontWeight.Bold))
                        if (providerName.isNotBlank()) {
                            Text(
                                text = "Search inside $providerName only",
                                color = pal.ink2, fontSize = 13.sp,
                            )
                        }
                    }
                }
                FilterGroup(pal, "Type", listOf("All", "Movie", "Web Series", "Video", "Anime", "Live TV", "18+"),
                    selected = draft.type.ifBlank { "All" }) {
                    draft = draft.copy(type = if (it == "All") "" else it)
                }
                FilterGroup(pal, "Genre", listOf(
                    "All", "Action", "Adventure", "Animation", "Biography", "Comedy",
                    "Crime", "Documentary", "Drama", "Family", "Fantasy", "History",
                    "Horror", "International", "Music", "Mystery", "Romance", "Sci-Fi",
                    "Sport", "Suspense", "Thriller", "War", "Western",
                ), selected = draft.genre.ifBlank { "All" }) {
                    draft = draft.copy(genre = if (it == "All") "" else it)
                }
                FilterGroup(pal, "Year", listOf("All", "2026", "2025", "2024", "2023", "2022", "Older"),
                    selected = draft.year.ifBlank { "All" }) {
                    draft = draft.copy(year = if (it == "All") "" else it)
                }
                FilterGroup(pal, "Language", listOf(
                    "All", "Hindi", "Bengali", "English", "Tamil", "Telugu",
                    "Malayalam", "Kannada", "Punjabi", "Korean", "Japanese",
                ), selected = draft.language.ifBlank { "All" }) {
                    draft = draft.copy(language = if (it == "All") "" else it)
                }
                FilterGroup(pal, "Quality", listOf("All", "4K", "1080p", "720p"),
                    selected = draft.quality.ifBlank { "All" }) {
                    draft = draft.copy(quality = if (it == "All") "" else it)
                }
                FilterGroup(pal, "Rating", listOf("All", "6+", "7+", "8+", "9+"),
                    selected = if (draft.ratingMin.isBlank()) "All" else draft.ratingMin + "+") {
                    draft = draft.copy(ratingMin = if (it == "All") "" else it.removeSuffix("+"))
                }
                FilterGroup(pal, "Sort", listOf("Latest", "Rating", "A-Z"),
                    selected = draft.sort) {
                    draft = draft.copy(sort = it)
                }
                Spacer(modifier = Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(gradChipBrush(pal))
                            .border(1.dp, pal.line, RoundedCornerShape(999.dp))
                            .clickable { draft = HomeFilter() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = "Clear all", color = pal.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .weight(1.4f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(gradSelectedBrush(pal))
                            .clickable { viewModel.applyFilter(draft) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = "Show results", color = pal.onGradient, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterGroup(
    pal: HomePalette,
    title: String,
    options: List<String>,
    selected: String,
    onPick: (String) -> Unit,
) {
    Spacer(modifier = Modifier.height(16.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        val (glyph, tile) = when (title) {
            "Type" -> ZaynGlyph.FILM to ZaynTiles.playback
            "Genre" -> ZaynGlyph.GRID to ZaynTiles.profiles
            "Year" -> ZaynGlyph.CALENDAR to ZaynTiles.media
            "Language" -> ZaynGlyph.GLOBE to ZaynTiles.language
            "Quality" -> ZaynGlyph.EYE to ZaynTiles.providers
            "Rating" -> ZaynGlyph.STAR to ZaynTiles.media
            else -> ZaynGlyph.LIST to ZaynTiles.general
        }
        ZaynIconTile(glyph, tile, size = 26.dp)
        Spacer(modifier = Modifier.width(9.dp))
        Text(text = title, style = gradHeadingStyle(pal, 15.sp, FontWeight.Bold))
    }
    Spacer(modifier = Modifier.height(9.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (option in options) {
            val on = option == selected
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (on) gradSelectedBrush(pal) else gradChipBrush(pal))
                    .border(1.dp, if (on) Color.Transparent else pal.line, RoundedCornerShape(999.dp))
                    .clickable { onPick(option) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                if (on) {
                    ZaynGlyphIcon(ZaynGlyph.CHECK, pal.onGradient, size = 13.dp)
                    Spacer(modifier = Modifier.width(5.dp))
                }
                Text(
                    text = option,
                    color = if (on) pal.onGradient else pal.ink2,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/**
 * (v2.1.70) Inner providers show the approved original icon
 * immediately; outer providers use their JSON iconUrl first,
 * then online search. Same shared ProviderIcon on
 * every page, icon + name together wherever the name shows.
 * See ProviderIcon.kt.
 */
@Composable
private fun ProviderIconTile(provider: HomeProvider, size: Dp) {
    ProviderIcon(name = provider.name, size = size, pluginName = provider.pluginName, iconUrl = provider.iconUrl)
}

@Composable
private fun ProviderTabs(pal: HomePalette, state: HomeUiState, viewModel: HomeViewModel, isTv: Boolean) {
    // (v2.1.33) Keep the SELECTED provider tab in view: the row used to
    // always start at the first tab, so a selected provider far to the
    // right was off-screen on app open. Scroll to it on first show
    // (instant) and on every selection change (animated), including the
    // boot restore. Manual scrolling is never fought: this runs only
    // when the selection or the provider set changes, and does nothing
    // when the selected tab is already fully visible.
    val tabsState = rememberLazyListState()
    val selectedIndex = state.providers.indexOfFirst { it.key == state.selectedKey }
    val providerKeys = state.providers.joinToString(",") { it.key }
    var firstTabScrollDone by remember { mutableStateOf(false) }
    LaunchedEffect(state.selectedKey, providerKeys) {
        if (selectedIndex < 0) return@LaunchedEffect
        val layout = tabsState.layoutInfo
        val visible = layout.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
        val fullyVisible = visible != null &&
            visible.offset >= layout.viewportStartOffset &&
            visible.offset + visible.size <= layout.viewportEndOffset
        if (!fullyVisible) {
            if (firstTabScrollDone) {
                tabsState.animateScrollToItem(selectedIndex)
            } else {
                tabsState.scrollToItem(selectedIndex)
            }
        }
        firstTabScrollDone = true
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = tabsState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(state.providers, key = { it.key }, contentType = { "provider" }) { provider ->
                val selected = provider.key == state.selectedKey
                var focused by remember { mutableStateOf(false) }
                // (v2.1.65) Square original-icon tile, no name text
                // (owner pick): tap loads that provider, selected
                // tile carries the ring. Name stays in the search
                // hint, hero tag and the provider picker.
                Box(
                    modifier = Modifier
                        .size(53.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .border(
                            width = when {
                                isTv && focused -> 3.dp
                                selected -> 2.5.dp
                                else -> 1.dp
                            },
                            color = when {
                                isTv && focused -> Color.White
                                selected -> pal.ink
                                else -> pal.line
                            },
                            shape = RoundedCornerShape(16.dp),
                        )
                        .onFocusChanged { focused = it.isFocused }
                        .focusable(enabled = isTv)
                        .clickable { viewModel.selectProvider(provider.key) }
                        .padding(2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ProviderIconTile(provider, size = 47.dp)
                    if (provider.healthBad) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFFF3B30))
                                .border(1.5.dp, pal.bg, CircleShape),
                        )
                    }
                }
            }
        }
        // Provider picker (grid) button.
        Box(
            modifier = Modifier
                .padding(end = 16.dp)
                .size(53.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(gradCardBrush(pal))
                .border(1.dp, pal.line, RoundedCornerShape(16.dp))
                .focusable(enabled = isTv)
                .clickable { viewModel.setPickerVisible(true) },
            contentAlignment = Alignment.Center,
        ) {
            ZaynIconTile(ZaynGlyph.GRID, ZaynTiles.providers, size = 42.dp)
        }
    }
}

@Composable
private fun Hero(
    pal: HomePalette,
    sizes: FormSizes,
    state: HomeUiState,
    viewModel: HomeViewModel,
    isTv: Boolean,
    focusRequester: FocusRequester,
) {
    // (v2.1.29 Bug 23) Clamp defensively as well as in the VM derive.
    val heroIndex = state.heroIndex.coerceIn(0, maxOf(0, state.heroItems.size - 1))
    val hero = state.heroItems.getOrNull(heroIndex) ?: return
    val provider = state.providers.firstOrNull { it.key == state.selectedKey }
    val tag = if (heroIndex == 0) (provider?.parent ?: provider?.name ?: "").uppercase() else hero.type.uppercase()
    var dragTotal by remember(hero.id) { mutableStateOf(0f) }
    // (v2.4.2) Hero design 6 "Edge Fade" (owner pick from the
    // 10-design preview): no card box — the banner runs edge to
    // edge (no side padding, no rounded corners), phone height
    // follows the preview's 16:12.5 frame, and the image's top
    // and bottom edges fade into the page background instead of
    // ending in a hard cut. Tablet/TV keep their hero height.
    Column(modifier = Modifier.padding(top = 16.dp)) {
        // (v2.1.29 P6) Hero rotation crossfades 300 ms (was a cut).
        Crossfade(targetState = hero, animationSpec = tween(240, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)), label = "hero") { h ->
            val resumeSecH = viewModel.resumeSecFor(h)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (sizes.sidePad <= 16.dp) Modifier.aspectRatio(16f / 9f)
                    else Modifier.height(sizes.heroH),
                )
                .pointerInput(h.id) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragTotal = 0f },
                        onHorizontalDrag = { _, dragAmount -> dragTotal += dragAmount },
                        onDragEnd = {
                            if (dragTotal < -40f) viewModel.heroNext()
                            else if (dragTotal > 40f) viewModel.heroPrev()
                        },
                    )
                },
        ) {
            // (v2.4.2) Edge Fade mask, preview-exact stops
            // (transparent -> opaque 9% -> opaque 82% ->
            // transparent), applied to the image + scrim layer
            // only so the title/buttons above stay fully opaque
            // and tappable. graphicsLayer alpha < 1 forces the
            // offscreen layer DstIn needs.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 0.99f }
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.11f to Color.Black,
                                0.68f to Color.Black,
                                0.99f to Color.Transparent,
                                startY = 0f,
                                endY = size.height,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
            ) {
            PosterImage(
                url = h.poster,
                // (v2.1.43) Hero painter gets the same headers the
                // prefetch already used — headerless hero 403'd on
                // hotlink CDNs while the card below painted.
                headers = h.effectivePosterHeaders(),
                contentDescription = h.title.ifBlank { "Hero image" },
                modifier = Modifier.fillMaxSize(),
                targetMaxPx = 1200,
                priority = true,
                fallbackProvider = h.providerName,
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.34f to Color(0x0F000000),
                            0.82f to Color(0xE0000000),
                        ),
                    ),
            )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            ) {
                val tagH = if (heroIndex == 0) tag else h.type.uppercase()
                if (tagH.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFFF43F5E), Color(0xFFF43F5E)),
                                    start = Offset.Zero, end = Offset.Infinite,
                                ),
                            )
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        ZaynGlyphIcon(ZaynGlyph.FILM, Color.White, size = 13.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tagH,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.7.sp,
                        )
                    }
                    Spacer(modifier = Modifier.height(9.dp))
                }
                // (v2.1.22) Preview h-compact title: 21px, line-height 1.15.
                // The hero HEIGHT stays 238dp (the preview's 165px clips
                // its own content stack — see REPORT.md).
                if (h.title.isBlank()) {
                    // (v2.1.96) Blank title = reserved-height
                    // skeleton bar, never the word "Untitled".
                    BlankTitleSkeleton(
                        Color.White.copy(alpha = 0.30f),
                        Modifier.fillMaxWidth(0.72f).height(24.dp),
                    )
                } else Text(
                    text = h.title,
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 30.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(3.dp))
                val meta = buildList {
                    if (h.year.isNotBlank()) add(h.year)
                    if (h.rating != null) add("★ %.1f".format(h.rating))
                    add(h.type.replaceFirstChar { it.uppercase() })
                }.joinToString("  •  ")
                Text(text = meta, color = Color.White.copy(alpha = 0.85f), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(13.dp))
                Row {
                    // Watch Now / Resume (initial TV focus target, like #h-hero-play).
                    var playFocused by remember { mutableStateOf(false) }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            // (v2.1.39) High contrast in both modes
                            // (owner screenshot, Light mode): near-solid
                            // black/white gradient + shadow + a border
                            // that separates the button from the hero
                            // poster/scrim behind it — white edge on the
                            // black Light button, dark edge on the white
                            // Dark button.
                            .shadow(10.dp, RoundedCornerShape(15.dp))
                            .clip(RoundedCornerShape(15.dp))
                            .background(gradHeroWatchBrush(pal))
                            .border(
                                1.5.dp,
                                if (pal.isDarkGrad) Color.Black.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.9f),
                                RoundedCornerShape(15.dp),
                            )
                            .then(if (isTv) Modifier.border(if (playFocused) 3.dp else 0.dp, if (playFocused) Color.White else Color.Transparent, RoundedCornerShape(12.dp)) else Modifier)
                            .onFocusChanged { playFocused = it.isFocused }
                            .focusRequester(focusRequester)
                            .focusable(enabled = isTv)
                            .clickable { viewModel.playHero(h) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ZaynGlyphIcon(
                                ZaynGlyph.PLAY,
                                if (pal.isDarkGrad) Color(0xFF050506) else Color.White,
                                size = 17.dp,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (resumeSecH > 0) "Resume • ${mmss(resumeSecH)}" else "Watch Now",
                                color = if (pal.isDarkGrad) Color(0xFF050506) else Color.White,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.2.sp,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    val added = viewModel.isPlanToWatch(h)
                    var ghostFocused by remember { mutableStateOf(false) }
                    // (v2.1.22) Preview round + button: 46px circle,
                    // rgba(255,255,255,.16), 1.5px rgba(255,255,255,.55), 22px.
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(if (added) gradSelectedBrush(pal) else gradCardBrush(pal))
                            .border(1.dp, pal.line, CircleShape)
                            .then(if (isTv) Modifier.border(if (ghostFocused) 3.dp else 0.dp, if (ghostFocused) Color.White else Color.Transparent, RoundedCornerShape(12.dp)) else Modifier)
                            .onFocusChanged { ghostFocused = it.isFocused }
                            .focusable(enabled = isTv)
                            .clickable { viewModel.togglePlanToWatch(h) },
                        contentAlignment = Alignment.Center,
                    ) {
                        ZaynGlyphIcon(if (added) ZaynGlyph.CHECK else ZaynGlyph.PLUS, if (added) pal.onGradient else pal.ink, size = 20.dp)
                    }
                }
            }
        }
        }
        // Hero dots.
        Row(
            modifier = Modifier.padding(start = sizes.sidePad + 2.dp, top = 15.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            state.heroItems.forEachIndexed { index, _ ->
                val active = index == heroIndex
                // (v2.1.22) Preview dots: 7px, active 22px pill radius 99
                // amber #fb923c (dark) / red (light), margin 12/0/4.
                Box(
                    modifier = Modifier
                        .size(width = if (active) 24.dp else 7.dp, height = 7.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(if (active) pal.amber else pal.dotInactive)
                        .clickable { viewModel.setHeroIndex(index) },
                )
            }
        }
    }
}

@Composable
private fun RailHead(pal: HomePalette, sizes: FormSizes, title: String, onSeeAll: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = sizes.sidePad, end = sizes.sidePad, top = 18.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val (glyph, tile) = when {
            title.contains("Continue", ignoreCase = true) -> ZaynGlyph.CLOCK to ZaynTiles.playback
            title.contains("Series", ignoreCase = true) -> ZaynGlyph.LIST to ZaynTiles.providers
            title.contains("Movie", ignoreCase = true) -> ZaynGlyph.FILM to ZaynTiles.media
            title.contains("Because", ignoreCase = true) -> ZaynGlyph.HEART to ZaynTiles.profiles
            title.contains("Trend", ignoreCase = true) -> ZaynGlyph.STAR to ZaynTiles.media
            else -> ZaynGlyph.GRID to ZaynTiles.forName(title)
        }
        ZaynIconTile(glyph, tile, size = 38.dp)
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = title,
            style = gradHeadingStyle(pal, 17.5.sp, FontWeight.ExtraBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onSeeAll != null) {
            Text(
                text = "See All",
                color = pal.seeAll,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(gradChipBrush(pal))
                    .border(1.dp, pal.line, RoundedCornerShape(999.dp))
                    .clickable { onSeeAll() }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun ContentRail(
    pal: HomePalette,
    sizes: FormSizes,
    items: List<HomeItem>,
    state: HomeUiState,
    viewModel: HomeViewModel,
    isTv: Boolean,
    // (v2.1.34) Category section for rail paging; null = fixed rail.
    section: HomeSection? = null,
) {
    val railState = rememberLazyListState()
    if (section != null) {
        // End sentinel: near the rail end, load the next provider
        // page for this category (VM guards duplicates/exhaustion).
        LaunchedEffect(railState, items.size, section.page, section.hasNext) {
            androidx.compose.runtime.snapshotFlow {
                railState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            }.collect { lastIndex ->
                if (lastIndex != null && items.isNotEmpty() &&
                    lastIndex >= items.size - 4 && section.hasNext && !section.loadingMore
                ) {
                    viewModel.loadMoreRail(section)
                }
            }
        }
    }
    LazyRow(
        state = railState,
        contentPadding = PaddingValues(start = sizes.sidePad, end = sizes.sidePad, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(sizes.railGap),
    ) {
        items(items, key = { it.id }, contentType = { "poster" }) { item ->
            ContentCard(pal, sizes, item, state.bottomTitles, viewModel, isTv, state.posterShowYear, state.posterShowRating, state.titleMaxChars)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContentCard(
    pal: HomePalette,
    sizes: FormSizes,
    item: HomeItem,
    showTitle: Boolean,
    viewModel: HomeViewModel,
    isTv: Boolean,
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
                    if (focused) Color.White else Color.Transparent,
                    RoundedCornerShape(15.dp),
                ) else Modifier,
            )
            .onFocusChanged { focused = it.isFocused }
            .focusable(enabled = isTv)
            // (v2.1.33) Long-press opens the options popup on Home
            // (was plain clickable — no menu at all, owner report).
            .combinedClickable(
                onClick = { viewModel.openDetails(item) },
                onLongClick = { viewModel.showItemMenu(item) },
            ),
    ) {
        PosterImage(
            url = item.poster,
            headers = item.effectivePosterHeaders(),
            contentDescription = item.title.ifBlank { "Poster" },
            modifier = Modifier
                .size(width = sizes.cardW, height = sizes.posterH)
                .clip(RoundedCornerShape(15.dp))
                .border(1.dp, pal.cardBorder, RoundedCornerShape(15.dp)),
            fallbackTitle = item.title,
            fallbackProvider = item.providerName,
        )
        if (showTitle) {
            Spacer(modifier = Modifier.height(8.dp))
            if (item.title.isBlank()) {
                BlankTitleSkeleton(
                    pal.ink2.copy(alpha = 0.28f),
                    Modifier.fillMaxWidth(0.82f).height(15.dp),
                )
            } else Text(
                text = limitTitleChars(item.title, titleMaxChars),
                color = pal.ink,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 17.sp,
            )
            val small = buildList {
                if (showYear && item.year.isNotBlank()) add(item.year)
                if (showRating && item.rating != null) add("★ %.1f".format(item.rating))
            }.joinToString("  •  ")
            if (small.isNotBlank()) {
                Text(text = small, color = pal.ink2, fontSize = 11.5.sp, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CwRail(pal: HomePalette, sizes: FormSizes, state: HomeUiState, viewModel: HomeViewModel, isTv: Boolean) {
    LazyRow(
        contentPadding = PaddingValues(start = sizes.sidePad, end = sizes.sidePad, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(sizes.railGap),
    ) {
        items(state.cw, key = { "cw-${it.base}" }, contentType = { "cw" }) { entry ->
            var focused by remember { mutableStateOf(false) }
            Column(
                modifier = Modifier
                    .width(sizes.cardW)
                    .then(
                        if (isTv) Modifier.border(
                            if (focused) 3.dp else 0.dp,
                            if (focused) Color.White else Color.Transparent,
                            RoundedCornerShape(15.dp),
                        ) else Modifier,
                    )
                    .onFocusChanged { focused = it.isFocused }
                    .focusable(enabled = isTv)
                    // (v2.1.23 Fix 13) Tap plays (as before); long-press
                    // opens the Continue Watching menu (MainActivity).
                    .combinedClickable(
                        onClick = { viewModel.playCw(entry) },
                        onLongClick = { viewModel.showCwMenu(entry) },
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = sizes.cardW, height = sizes.posterH)
                        .clip(RoundedCornerShape(15.dp)),
                ) {
                    PosterImage(
                        url = entry.poster,
                        contentDescription = entry.title,
                        modifier = Modifier.fillMaxSize(),
                        fallbackTitle = entry.title,
                        fallbackProvider = entry.providerName,
                    )
                    // Progress bar overlay (JS .cw-thumb .bar).
                    val frac = if (entry.durSec > 0) (entry.posSec.toFloat() / entry.durSec.toFloat()).coerceIn(0f, 1f) else 0f
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(4.dp)
                            .background(gradTrackBrush(pal)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac)
                                .height(4.dp)
                                .background(
                                    Brush.linearGradient(
                                        listOf(ZaynTiles.playback.first, ZaynTiles.playback.second),
                                    ),
                                ),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                val ep = if (entry.ep.isNotBlank()) " • ${entry.ep}" else ""
                Text(
                    // (v2.1.27 Fix 6) "Title max length" applies here
                    // too; the year/rating line does not exist on CW
                    // cards (they show the position instead).
                    text = limitTitleChars(entry.title, state.titleMaxChars) + ep,
                    color = pal.ink,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 17.sp,
                )
                Text(
                    text = mmss(entry.posSec) + if (entry.durSec > 0) " / ${mmss(entry.durSec)}" else "",
                    color = pal.ink2,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

// (v2.1.29 C7) Skeleton shimmer: alpha pulse .45 -> 1, 1.2 s.
@Composable
private fun skeletonAlpha(): androidx.compose.runtime.State<Float> {
    val transition = rememberInfiniteTransition(label = "skeleton")
    return transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Reverse),
        label = "skeletonAlpha",
    )
}

@Composable
private fun SkeletonHero(pal: HomePalette, sizes: FormSizes) {
    val shimmer = skeletonAlpha()
    // (v2.4.2) Matches the Edge Fade hero geometry (full-bleed,
    // phone 16:12.5) so content does not jump when it lands.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
            .then(
                if (sizes.sidePad <= 16.dp) Modifier.aspectRatio(16f / 9f)
                else Modifier.height(sizes.heroH),
            )
            .graphicsLayer { alpha = shimmer.value }
            .background(gradChipBrush(pal)),
    )
}

@Composable
private fun SkeletonRail(pal: HomePalette, sizes: FormSizes, title: String) {
    val shimmer = skeletonAlpha()
    Column(modifier = Modifier.padding(top = 16.dp)) {
        Text(
            text = title,
            // (v2.1.29 C7) 18sp like the real RailHead (was 17, titles jumped).
            style = gradHeadingStyle(pal, 17.5.sp, FontWeight.ExtraBold),
            modifier = Modifier.padding(start = sizes.sidePad + 2.dp, bottom = 10.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(start = sizes.sidePad, end = sizes.sidePad),
            horizontalArrangement = Arrangement.spacedBy(sizes.railGap),
        ) {
            items(5) {
                Column(modifier = Modifier.width(sizes.cardW)) {
                    Box(
                        modifier = Modifier
                            .size(width = sizes.cardW, height = sizes.posterH)
                            .graphicsLayer { alpha = shimmer.value }
                            .clip(RoundedCornerShape(15.dp))
                            .background(gradChipBrush(pal)),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.8f)
                            .height(12.dp)
                            .graphicsLayer { alpha = shimmer.value }
                            .clip(RoundedCornerShape(6.dp))
                            .background(gradChipBrush(pal)),
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyState(pal: HomePalette, viewModel: HomeViewModel) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 64.dp, start = 32.dp, end = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ZaynIconTile(ZaynGlyph.GRID, ZaynTiles.providers, size = 48.dp)
        Spacer(modifier = Modifier.height(16.dp))
        Text(text = "No provider selected", style = gradHeadingStyle(pal, 18.sp, FontWeight.Bold))
        Spacer(modifier = Modifier.height(9.dp))
        Text(
            text = "Turn a provider on from Settings → Provider — its content will appear here.",
            color = pal.ink2,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(20.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(gradSelectedBrush(pal))
                .clickable { viewModel.openProviders() }
                .padding(horizontal = 22.dp, vertical = 13.dp),
        ) {
            Text(text = "Open Provider", color = pal.onGradient, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        // (v2.1.25 Fix 2) Visible retry for a failed provider load:
        // the old empty state offered only "Open Provider", so a
        // cold-start manifest failure left the user with no way back
        // except restart / navigate-away-and-back. Re-runs the network
        // provider load (bounded 3×3 s retries inside loadProviders).
        Spacer(modifier = Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, pal.line, RoundedCornerShape(12.dp))
                .clickable { viewModel.retryProviders() }
                .padding(horizontal = 22.dp, vertical = 13.dp),
        ) {
            Text(text = "Try Again", color = pal.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun FeedErrorBanner(pal: HomePalette, sizes: FormSizes, message: String, viewModel: HomeViewModel) {
    // (v2.1.27 Fix 1) Error + Try Again over a stale feed: the previous
    // provider's content stays visible below, but the failure is named
    // and retryable instead of silent.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = sizes.sidePad, vertical = 6.dp)
            .clip(RoundedCornerShape(26.dp))
            .border(1.dp, pal.line, RoundedCornerShape(26.dp))
            .background(gradCardBrush(pal))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        ZaynIconTile(ZaynGlyph.INFO, ZaynTiles.playback)
        Spacer(modifier = Modifier.width(11.dp))
        Text(
            text = message,
            color = pal.ink,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(gradSelectedBrush(pal))
                .clickable { viewModel.retryFeed() }
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(text = "Try Again", color = pal.onGradient, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ErrorState(pal: HomePalette, message: String, viewModel: HomeViewModel) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp, start = 32.dp, end = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ZaynIconTile(ZaynGlyph.INFO, ZaynTiles.playback, size = 48.dp)
        Spacer(modifier = Modifier.height(16.dp))
        Text(text = message, color = pal.ink, fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(modifier = Modifier.height(20.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(gradSelectedBrush(pal))
                .clickable { viewModel.retryFeed() }
                .padding(horizontal = 22.dp, vertical = 13.dp),
        ) {
            Text(text = "Try Again", color = pal.onGradient, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProviderPickerSheet(pal: HomePalette, state: HomeUiState, viewModel: HomeViewModel) {
    // (v2.1.30 provider reorder) Long-press drag to arrange
    // providers in the owner's own order; Home tabs follow it.
    // `rows` is the sheet's working copy — live-swapped while
    // dragging, committed to the ViewModel on release. It re-syncs
    // from state whenever providers change and no drag is active.
    val rows = remember { mutableStateListOf<HomeProvider>() }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var rowHeightPx by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.providers) {
        if (draggingKey == null) {
            rows.clear()
            rows.addAll(state.providers)
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x80000000))
            .clickable { viewModel.setPickerVisible(false) },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                // (v2.1.30) Near-opaque glass sheet (was pal.panel,
                // 6%-white glass — posters and text showed straight
                // through the provider names, unreadable). sheetBg
                // keeps a hint of glass at ~94% opacity.
                .background(gradSheetBrush(pal))
                .border(1.dp, pal.line, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                // Consume taps on the sheet so they do not dismiss via the scrim.
                .clickable { }
                .padding(bottom = 24.dp),
        ) {
            // Drag handle.
            Box(
                modifier = Modifier
                    .padding(top = 10.dp)
                    .align(Alignment.CenterHorizontally)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(pal.lineStrong),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ZaynIconTile(ZaynGlyph.GRID, ZaynTiles.providers)
                    Spacer(modifier = Modifier.width(11.dp))
                    Column {
                    Text(text = "Select Provider", style = gradHeadingStyle(pal, 17.sp, FontWeight.Bold))
                    Text(
                        text = "Long-press and drag to arrange your order",
                        color = pal.ink2,
                        fontSize = 12.sp,
                    )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(gradChipBrush(pal))
                        .border(1.dp, pal.line, CircleShape)
                        .clickable { viewModel.setPickerVisible(false) }
                        .padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ZaynGlyphIcon(ZaynGlyph.X, pal.ink2, size = 16.dp)
                }
            }
            // (v2.1.68) Default order: undo the owner's own
            // arrangement and go back to the repo (JSON) order.
            // Same chip material as the sheet's close button;
            // works phone + TV, Dark + Light via palette.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(gradChipBrush(pal))
                        .border(1.dp, pal.line, RoundedCornerShape(999.dp))
                        .clickable { viewModel.resetProviderOrder() }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ZaynGlyphIcon(ZaynGlyph.UPDATE, pal.ink2, size = 14.dp)
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = "Default order",
                        color = pal.ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(rows, key = { it.key }, contentType = { "provider" }) { provider ->
                    val selected = provider.key == state.selectedKey
                    val dragging = provider.key == draggingKey
                    Row(
                        modifier = Modifier
                            .animateItem(placementSpec = tween(220, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)))
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 2.dp)
                            .onSizeChanged { rowHeightPx = it.height }
                            .zIndex(if (dragging) 1f else 0f)
                            .graphicsLayer {
                                if (dragging) {
                                    translationY = dragOffsetY
                                    scaleX = 1.02f
                                    scaleY = 1.02f
                                }
                            }
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected || dragging) gradCardBrush(pal) else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
                            .pointerInput(provider.key) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        draggingKey = provider.key
                                        dragIndex = rows.indexOfFirst { it.key == provider.key }
                                        dragOffsetY = 0f
                                    },
                                    onDragEnd = {
                                        viewModel.reorderProviders(rows.map { it.key })
                                        draggingKey = null
                                        dragIndex = -1
                                        dragOffsetY = 0f
                                    },
                                    onDragCancel = {
                                        viewModel.reorderProviders(rows.map { it.key })
                                        draggingKey = null
                                        dragIndex = -1
                                        dragOffsetY = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        if (rowHeightPx <= 0 || dragIndex < 0) return@detectDragGesturesAfterLongPress
                                        dragOffsetY += dragAmount.y
                                        while (dragOffsetY > rowHeightPx / 2f && dragIndex < rows.lastIndex) {
                                            val moved = rows.removeAt(dragIndex)
                                            dragIndex++
                                            rows.add(dragIndex, moved)
                                            dragOffsetY -= rowHeightPx
                                        }
                                        while (dragOffsetY < -rowHeightPx / 2f && dragIndex > 0) {
                                            val moved = rows.removeAt(dragIndex)
                                            dragIndex--
                                            rows.add(dragIndex, moved)
                                            dragOffsetY += rowHeightPx
                                        }
                                    },
                                )
                            }
                            .clickable {
                                viewModel.selectProvider(provider.key)
                                viewModel.setPickerVisible(false)
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // (v2.1.65) Same original icon as the Home
                        // tiles; the name stays here (reorder list).
                        ProviderIconTile(provider, size = 40.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = provider.name, color = pal.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(text = provider.parent, color = pal.ink2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (provider.healthBad) {
                            ZaynGlyphIcon(ZaynGlyph.INFO, pal.ink2, size = 16.dp)
                        }
                        if (selected) {
                            ZaynIconTile(ZaynGlyph.CHECK, ZaynTiles.update, size = 26.dp)
                        }
                        // Drag handle affordance (long-press anywhere
                        // on the row starts the drag).
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            repeat(3) {
                                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    repeat(2) {
                                        Box(
                                            modifier = Modifier
                                                .size(4.dp)
                                                .clip(CircleShape)
                                                .background(pal.ink2.copy(alpha = 0.55f)),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (state.providers.isEmpty()) {
                    item {
                        Text(
                            text = "No providers for this media type — turn a provider on from Settings → Provider.",
                            color = pal.ink2,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(18.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * (v2.1.33) Compact Home long-press popup — opens ON Home for any
 * content card and Continue Watching card (owner: never navigate to
 * another page; small, neat, black-and-white, fits the app). Every
 * row is a real action in HomeViewModel (same engine arms as the
 * Browse long-press menu): details, play, start from beginning (CW),
 * library add/remove, mark as watched, remove from CW.
 */
@Composable
private fun HomeLongPressPopup(
    pal: HomePalette,
    item: HomeItem,
    cw: CwEntry?,
    viewModel: HomeViewModel,
) {
    Dialog(
        onDismissRequest = { viewModel.dismissItemMenu() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x73000000))
                .clickable { viewModel.dismissItemMenu() },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 28.dp)
                    .widthIn(max = 320.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(gradSheetBrush(pal))
                    .border(1.dp, pal.line, RoundedCornerShape(26.dp))
                    .clickable { }
                    .padding(vertical = 14.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PosterImage(
                        url = item.poster,
                        headers = item.effectivePosterHeaders(),
                        contentDescription = item.title,
                        modifier = Modifier
                            .size(width = 44.dp, height = 62.dp)
                            .clip(RoundedCornerShape(8.dp)),
                        fallbackProvider = item.providerName,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        if (item.title.isBlank()) {
                            BlankTitleSkeleton(
                                pal.ink2.copy(alpha = 0.28f),
                                Modifier.fillMaxWidth(0.70f).height(18.dp),
                            )
                        } else Text(
                            text = item.title,
                            style = gradHeadingStyle(pal, 15.sp, FontWeight.Bold),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 18.sp,
                        )
                        val sub = buildList {
                            if (cw != null && cw.ep.isNotBlank()) add(cw.ep)
                            if (item.year.isNotBlank()) add(item.year)
                            if (cw != null && cw.durSec > 0) {
                                add("${mmss(cw.posSec)} / ${mmss(cw.durSec)}")
                            }
                        }.joinToString("  •  ")
                        if (sub.isNotBlank()) {
                            Text(
                                text = sub,
                                color = pal.ink2,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                HomeLpRow(pal, "Go to details") { viewModel.lpDetails(item) }
                HomeLpRow(pal, "Play") { viewModel.lpPlay(item, cw) }
                HomeLpRow(pal, "Play in external player") { viewModel.lpPlayExternal(item, cw) }
                if (cw != null) {
                    HomeLpRow(pal, "Start from beginning") {
                        viewModel.lpPlayFromBeginning(item, cw)
                    }
                }
                HomeLpRow(
                    pal,
                    if (viewModel.lpInLibrary(item)) "Remove from library" else "Add to library",
                ) { viewModel.lpLibraryToggle(item) }
                HomeLpRow(pal, "Mark as watched") { viewModel.lpMarkWatched(item) }
                if (cw != null) {
                    HomeLpRow(pal, "Remove from Continue Watching") {
                        viewModel.lpRemoveCw(cw)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeLpRow(pal: HomePalette, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 59.dp)
            .height(1.dp)
            .background(pal.line.copy(alpha = 0.55f)),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val (glyph, tile) = when {
            label.contains("details", ignoreCase = true) -> ZaynGlyph.INFO to ZaynTiles.language
            label.contains("beginning", ignoreCase = true) -> ZaynGlyph.CLOCK to ZaynTiles.media
            label.contains("library", ignoreCase = true) -> ZaynGlyph.LIBRARY to ZaynTiles.profiles
            label.contains("watched", ignoreCase = true) -> ZaynGlyph.CHECK to ZaynTiles.update
            label.contains("Remove", ignoreCase = true) -> ZaynGlyph.TRASH to ZaynTiles.playback
            else -> ZaynGlyph.PLAY to ZaynTiles.playback
        }
        ZaynIconTile(glyph, tile, size = 38.dp)
        Spacer(modifier = Modifier.width(11.dp))
        Text(
            text = label,
            color = pal.ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
