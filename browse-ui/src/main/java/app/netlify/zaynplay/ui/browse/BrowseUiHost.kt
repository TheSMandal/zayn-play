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
    val pal = if (dark) BrowseDarkPalette else BrowseLightPalette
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
            // At the Browse root MainActivity handles double-back-to-exit.
            viewModel.goHome()
        }
    }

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
        // Bottom dock on Browse roots only (Search / ProviderSearch / Library).
        // Details/List show only the header back button (clean pop, Q11).
        when (dest) {
            is BrowseDestination.Search -> BrowseDock(
                pal, "search",
                onHome = { viewModel.goHome() },
                onSearch = {},
                onLibrary = { viewModel.navigateTo(BrowseDestination.Library) },
            )
            is BrowseDestination.ProviderSearch -> BrowseDock(
                pal, "search",
                onHome = { viewModel.goHome() },
                onSearch = { viewModel.navigateTo(BrowseDestination.Search) },
                onLibrary = { viewModel.navigateTo(BrowseDestination.Library) },
            )
            is BrowseDestination.Library -> BrowseDock(
                pal, "library",
                onHome = { viewModel.goHome() },
                onSearch = { viewModel.navigateTo(BrowseDestination.Search) },
                onLibrary = {},
            )
            else -> Unit
        }
    }
}
