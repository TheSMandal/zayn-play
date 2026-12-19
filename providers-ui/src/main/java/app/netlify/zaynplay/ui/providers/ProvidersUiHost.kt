package app.netlify.zaynplay.ui.providers

import app.netlify.zaynplay.ui.home.ZaynDirection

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext

/**
 * (Phase 4 native Providers) Plain (NOT @Composable) entry point for
 * the Providers screens — the ONLY place `setContent {
 * ProvidersScreen(...) }` may exist, mirroring HomeUiHost /
 * BrowseUiHost / AccountUiHost. :app never invokes a composable.
 */
object ProvidersUiHost {
    fun attach(composeView: ComposeView, viewModel: ProvidersViewModel) {
        composeView.setContent { ZaynDirection { ProvidersScreen(viewModel) } }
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
        // (instant-fix) An empty stack must never paint a
        // theme-background-only blank screen (black in Dark,
        // white in Light) if this host becomes visible before
        // navigateAsRoot lands or after goHome/goSettings
        // cleared the stack: restore the List root at once.
        LaunchedEffect(Unit) { viewModel.navigateAsRoot(ProvidersDestination.List) }
        Box(modifier = Modifier.fillMaxSize().background(pal.gradientBgBrush())) {
            ProvidersListScreen(pal, viewModel)
        }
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
        // (Gradient look) Bg gradient in both modes (preview .scr).
        Column(modifier = Modifier.fillMaxSize().background(pal.gradientBgBrush())) {
            Box(modifier = Modifier.weight(1f)) {
                // (v2.1.29 P1) Fade 180 ms + slide 12dp by stack depth.
                val depth = state.backStack.size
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
                    label = "providersDest",
                ) { target ->
                    when (target) {
                        is ProvidersDestination.List -> ProvidersListScreen(pal, viewModel)
                        is ProvidersDestination.RepoDetail -> RepoDetailScreen(pal, viewModel, target.repoId)
                        is ProvidersDestination.TestAll -> TestAllScreen(pal, viewModel)
                        is ProvidersDestination.AddSite -> AddSiteScreen(pal, viewModel, target.repoId)
                    }
                }
            }
        }
    }
}
