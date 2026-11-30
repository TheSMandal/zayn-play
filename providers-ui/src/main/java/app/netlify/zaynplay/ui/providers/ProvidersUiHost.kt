package app.netlify.zaynplay.ui.providers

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
 * (Phase 4 native Providers) Plain (NOT @Composable) entry point for
 * the Providers screens — the ONLY place `setContent {
 * ProvidersScreen(...) }` may exist, mirroring HomeUiHost /
 * BrowseUiHost / AccountUiHost. :app never invokes a composable.
 */
object ProvidersUiHost {
    fun attach(composeView: ComposeView, viewModel: ProvidersViewModel) {
        composeView.setContent { ProvidersScreen(viewModel) }
    }
}

@Composable
fun ProvidersScreen(viewModel: ProvidersViewModel) {
    val state by viewModel.uiState.collectAsState()
    val dark = isSystemInDarkTheme()
    val pal = if (dark) ProvidersDarkPalette else ProvidersLightPalette
    val context = LocalContext.current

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
            // At the Providers root MainActivity handles double-back-to-exit.
            viewModel.goHome()
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(pal.bg)) {
        Box(modifier = Modifier.weight(1f)) {
            when (dest) {
                is ProvidersDestination.List -> ProvidersListScreen(pal, viewModel, onBack)
                is ProvidersDestination.RepoDetail -> RepoDetailScreen(pal, viewModel, dest.repoId, onBack)
                is ProvidersDestination.TestAll -> TestAllScreen(pal, viewModel, onBack)
                is ProvidersDestination.AddSite -> AddSiteScreen(pal, viewModel, dest.repoId, onBack)
            }
        }
    }
}
