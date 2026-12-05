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
import app.netlify.zaynplay.ui.home.SmokyHomeMeshBackground
import app.netlify.zaynplay.ui.home.smokyHomeTokens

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

    // (v2.1.25 Fix 8) No in-header back navigation: the header is
    // title-only, and system Back is handled by MainActivity
    // (handleOnBackPressed -> pvm.popBack(), List root -> showHome()).

    // (v2.1.25 full-app audit) The ember-blobs mesh belongs here:
    // the Smoky spec defines the mesh as the page background (base
    // #0a0a0f + three blobs), and EVERY other screen draws it — Home,
    // Browse host, Settings hub/sub-pages, Downloads, Login. Providers
    // was the only flat-#0a0a0f family. Same form as the hub: home-ui's
    // SmokyHomeMeshBackground (identical blob geometry to the hub's
    // mesh; providers-ui already depends on :home-ui). Dark bg is
    // Transparent in the palette so the mesh shows through, exactly
    // like BrowseUiHost.
    Box(modifier = Modifier.fillMaxSize()) {
        if (dark) SmokyHomeMeshBackground(smokyHomeTokens())
        Column(modifier = Modifier.fillMaxSize().background(pal.bg)) {
            Box(modifier = Modifier.weight(1f)) {
                when (dest) {
                    is ProvidersDestination.List -> ProvidersListScreen(pal, viewModel)
                    is ProvidersDestination.RepoDetail -> RepoDetailScreen(pal, viewModel, dest.repoId)
                    is ProvidersDestination.TestAll -> TestAllScreen(pal, viewModel)
                    is ProvidersDestination.AddSite -> AddSiteScreen(pal, viewModel, dest.repoId)
                }
            }
        }
    }
}
