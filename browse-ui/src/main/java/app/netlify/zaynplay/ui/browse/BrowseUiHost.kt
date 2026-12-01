package app.netlify.zaynplay.ui.browse

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext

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
    val state by viewModel.uiState.collectAsState()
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
    val toast = state.toast
    LaunchedEffect(toast) {
        if (toast != null) {
            Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
            viewModel.consumeToast()
        }
    }

    val dest = state.backStack.lastOrNull()
    if (dest == null) {
        Box(modifier = Modifier.fillMaxSize().background(pal.bg))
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
        if (dark) SmokyBrowseMeshBackground(tokens!!)
        Column(modifier = Modifier.fillMaxSize().background(pal.bg)) {
            Box(modifier = Modifier.weight(1f)) {
            when (dest) {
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
        when (dest) {
            is BrowseDestination.Search -> BrowseDock(
                pal, "search",
                onHome = { viewModel.goHome() },
                onSearch = {},
                onLibrary = { viewModel.navigateTo(BrowseDestination.Library) },
                onDownloads = { viewModel.goDownloads() },
                onSettings = { viewModel.goSettings() },
            )
            is BrowseDestination.ProviderSearch -> BrowseDock(
                pal, "search",
                onHome = { viewModel.goHome() },
                onSearch = { viewModel.navigateTo(BrowseDestination.Search) },
                onLibrary = { viewModel.navigateTo(BrowseDestination.Library) },
                onDownloads = { viewModel.goDownloads() },
                onSettings = { viewModel.goSettings() },
            )
            is BrowseDestination.Library -> BrowseDock(
                pal, "library",
                onHome = { viewModel.goHome() },
                onSearch = { viewModel.navigateTo(BrowseDestination.Search) },
                onLibrary = {},
                onDownloads = { viewModel.goDownloads() },
                onSettings = { viewModel.goSettings() },
            )
            is BrowseDestination.Details -> BrowseDock(
                pal, "home",
                onHome = { viewModel.goHome() },
                onSearch = { viewModel.navigateTo(BrowseDestination.Search) },
                onLibrary = { viewModel.navigateTo(BrowseDestination.Library) },
                onDownloads = { viewModel.goDownloads() },
                onSettings = { viewModel.goSettings() },
            )
            else -> Unit
        }
        }
    }
}
