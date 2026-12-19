package app.netlify.zaynplay.ui.browse

import android.widget.Toast
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import app.netlify.zaynplay.ui.home.HomeItem

/**
 * (Phase 2 native Browse) Plain (NOT @Composable) entry point for the
 * Browse screens — the ONLY place `setContent { BrowseScreen(...) }` may
 * exist, mirroring HomeUiHost. :app never invokes a composable.
 */
object BrowseUiHost {
    fun attach(composeView: ComposeView, viewModel: BrowseViewModel) {
        composeView.setContent { BrowseScreen(viewModel) }
    }
}

@Composable
fun BrowseScreen(viewModel: BrowseViewModel) {
    val stateState = viewModel.uiState.collectAsState()
    val toast by remember { derivedStateOf { stateState.value.toast } }
    val backStack by remember { derivedStateOf { stateState.value.backStack } }
    val cwMenu by remember { derivedStateOf { stateState.value.cwMenu } }
    val library by remember { derivedStateOf { stateState.value.library } }
    val dark = isSystemInDarkTheme()
    // (v2.1.22) Smoky Noir in dark mode: the glass palette (bg
    // Transparent) over the ember mesh drawn behind; light mode
    // keeps BrowseLightPalette.
    val tokens = if (dark) smokyBrowseTokens() else null
    val pal = if (dark) smokyBrowsePalette(tokens!!) else BrowseLightPalette
    val isTv = viewModel.formFactor == "tv"
    val sizes = browseSizesFor(viewModel.formFactor)
    val context = LocalContext.current

    // Q5 decision: Android Toast (as MainActivity does for double-back).
    LaunchedEffect(toast) {
        if (toast != null) {
            Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
            viewModel.consumeToast()
        }
    }

    val dest = backStack.lastOrNull()
    if (dest == null) {
        Box(modifier = Modifier.fillMaxSize().background(gradBgBrush(pal)))
        return
    }

    val onBack: () -> Unit = {
        if (!viewModel.popBack()) {
            // At the Browse root the in-screen ‹ button goes Home;
            // (v2.1.23) system Back at the root does the same via
            // MainActivity (showHome), not double-back-to-exit.
            viewModel.goHome()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // (v2.1.30) Reference floating pill nav (owner, 2026-12-16):
        // content fills the WHOLE screen behind/under the floating
        // glass pill — no black band; each screen's scroll bottom
        // padding clears the pill.
        Box(modifier = Modifier.fillMaxSize().background(gradBgBrush(pal))) {
            // (v2.1.29 P1) Screen transition: fade 180 ms + slide
            // 12dp, direction by back-stack depth (push forward,
            // pop/root-switch back). Dock stays outside, unanimated.
            val depth = backStack.size
            var prevDepth by remember { mutableIntStateOf(depth) }
            val forward = depth >= prevDepth
            LaunchedEffect(depth) { prevDepth = depth }
            val slidePx = with(LocalDensity.current) { 12.dp.roundToPx() }
            AnimatedContent(
                targetState = dest,
                transitionSpec = {
                    (fadeIn(tween(240, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) + slideInHorizontally(tween(240, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) {
                        if (forward) slidePx else -slidePx
                    }) togetherWith
                        (fadeOut(tween(160, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) + slideOutHorizontally(tween(160, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) {
                            if (forward) -slidePx else slidePx
                        })
                },
                label = "browseDest",
            ) { target ->
                when (target) {
                    is BrowseDestination.Search -> SearchScreen(pal, sizes, isTv, viewModel, false, onBack)
                    is BrowseDestination.ProviderSearch -> SearchScreen(pal, sizes, isTv, viewModel, true, onBack)
                    is BrowseDestination.Details -> DetailsScreen(pal, sizes, isTv, viewModel, onBack)
                    is BrowseDestination.List -> ListScreen(pal, sizes, isTv, viewModel, onBack)
                    is BrowseDestination.Library -> LibraryScreen(pal, sizes, isTv, viewModel, onBack)
                }
            }
        // (v2.1.22) Bottom dock on every Browse page that shows one
        // in the preview — Search, ProviderSearch, Library AND Details
        // (the preview's Details phone shows the 5-item dock with Home
        // active; Q11's no-dock-on-Details rule is superseded by the
        // preview). List keeps no dock (not one of the 8 preview
        // pages). Downloads/Settings leave Browse via BrowseNav.Go.
        Box(modifier = Modifier.align(Alignment.BottomCenter)) {
        when (dest) {
            is BrowseDestination.Search -> BrowseDock(
                pal, "search",
                onHome = { viewModel.goHome() },
                onSearch = {},
                onLibrary = { viewModel.switchRoot(BrowseDestination.Library) },
                onDownloads = { viewModel.goDownloads() },
                onSettings = { viewModel.goSettings() },
            )
            is BrowseDestination.ProviderSearch -> BrowseDock(
                pal, "search",
                onHome = { viewModel.goHome() },
                onSearch = { viewModel.switchRoot(BrowseDestination.Search) },
                onLibrary = { viewModel.switchRoot(BrowseDestination.Library) },
                onDownloads = { viewModel.goDownloads() },
                onSettings = { viewModel.goSettings() },
            )
            is BrowseDestination.Library -> BrowseDock(
                pal, "library",
                onHome = { viewModel.goHome() },
                onSearch = { viewModel.switchRoot(BrowseDestination.Search) },
                onLibrary = {},
                onDownloads = { viewModel.goDownloads() },
                onSettings = { viewModel.goSettings() },
            )
            is BrowseDestination.Details -> BrowseDock(
                pal, "home",
                onHome = { viewModel.goHome() },
                onSearch = { viewModel.switchRoot(BrowseDestination.Search) },
                onLibrary = { viewModel.switchRoot(BrowseDestination.Library) },
                onDownloads = { viewModel.goDownloads() },
                onSettings = { viewModel.goSettings() },
            )
            else -> Unit
        }
        }
        }
    }

    // (v2.1.23 Fix 13) Host-level Continue Watching menu, opened from a
    // Home CW long-press (MainActivity → showCwMenu). Same menu and same
    // real actions as the CW list's long-press — no second menu system.
    cwMenu?.let { entry ->
        val hist = library.history.firstOrNull { it.base == entry.base }
            ?: HistoryEntry(
                base = entry.base, title = entry.title, url = entry.url,
                providerName = entry.providerName, poster = entry.poster,
                posSec = entry.posSec, durSec = entry.durSec, ep = entry.ep,
                updatedAt = entry.updatedAt,
            )
        val item = HomeItem(
            id = "cw-${entry.base}", title = entry.title,
            type = if (entry.ep.isNotBlank()) "series" else "movie",
            poster = entry.poster, year = "", rating = null, url = entry.url,
            apiName = entry.providerName, providerName = entry.providerName, mainUrl = "",
        )
        LongPressMenu(
            pal = pal,
            item = item,
            cw = entry,
            inLibrary = library.entries.any { it.url == entry.url },
            onDismiss = { viewModel.dismissCwMenu() },
            onDetails = { viewModel.dismissCwMenu(); viewModel.navigateTo(BrowseDestination.Details(item)) },
            onPlay = { viewModel.dismissCwMenu(); viewModel.playHistory(hist) },
            onPlayExternal = { viewModel.dismissCwMenu(); viewModel.playHistory(hist, forceExternal = true) },
            onPlayFromBeginning = { viewModel.dismissCwMenu(); viewModel.playFromBeginning(hist) },
            onMarkWatched = {
                viewModel.dismissCwMenu()
                // (v2.1.29 Bug 10) Creates a completed entry if none.
                viewModel.markWatchedItem(item)
            },
            onLibraryToggle = {
                viewModel.dismissCwMenu()
                val libEntry = library.entries.firstOrNull { it.url == entry.url }
                if (libEntry != null) viewModel.toggleLibraryMembership(libEntry)
                else viewModel.addToLibraryAsPlanToWatch(item)
            },
            onRemove = { viewModel.dismissCwMenu(); viewModel.removeFromContinueWatching(hist) },
        )
    }
}
