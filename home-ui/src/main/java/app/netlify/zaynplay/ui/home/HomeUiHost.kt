package app.netlify.zaynplay.ui.home

import androidx.compose.ui.platform.ComposeView

/**
 * (Phase-1 Stabilization, Step 1 — `:home-ui` split)
 * Plain (NOT @Composable) entry point for the Compose Home screen.
 * This is the ONLY place `setContent { HomeScreen(...) }` may exist:
 * the call site must live in `:home-ui` so `:app` never invokes a
 * composable and never needs the Compose compiler plugin.
 */
object HomeUiHost {
    fun attach(composeView: ComposeView, viewModel: HomeViewModel) {
        composeView.setContent { ZaynDirection { HomeScreen(viewModel) } }
    }
}
