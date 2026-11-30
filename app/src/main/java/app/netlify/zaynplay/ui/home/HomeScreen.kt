package app.netlify.zaynplay.ui.home

import androidx.compose.runtime.Composable

// BISECT STUB (temporary, diagnostic only): the full Home UI is restored
// from /tmp/phase1-bisect-backup/ after this experiment. Kept minimal to
// test whether the CONFLICTING_JVM_DECLARATIONS crash lives in the Home UI
// files or in HomeViewModel / MainActivity / build config.
@Composable
fun HomeScreen(viewModel: HomeViewModel) {
}
