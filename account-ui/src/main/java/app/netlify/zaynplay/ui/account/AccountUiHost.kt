package app.netlify.zaynplay.ui.account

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
 * (Phase 3 native Account & Settings) Plain (NOT @Composable) entry
 * point for the Account screens — the ONLY place
 * `setContent { AccountScreen(...) }` may exist, mirroring
 * HomeUiHost / BrowseUiHost. :app never invokes a composable.
 */
object AccountUiHost {
    fun attach(composeView: ComposeView, viewModel: AccountViewModel) {
        composeView.setContent { AccountScreen(viewModel) }
    }
}

@Composable
fun AccountScreen(viewModel: AccountViewModel) {
    val state by viewModel.uiState.collectAsState()
    val dark = isSystemInDarkTheme()
    val pal = if (dark) AccountDarkPalette else AccountLightPalette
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
            // (Phase 5A) At the boot-login root, Back must NEVER take a
            // signed-out user Home: MainActivity double-backs to exit
            // (AccountNav.ExitApp). Any other Account root still goes
            // Home, as before.
            if (viewModel.bootLoginMode) viewModel.onNavigate(AccountNav.ExitApp)
            else viewModel.goHome()
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(pal.bg)) {
        Box(modifier = Modifier.weight(1f)) {
            when (dest) {
                is AccountDestination.Login -> LoginScreen(pal, viewModel, onBack)
                is AccountDestination.Otp -> OtpScreen(pal, viewModel, onBack)
                is AccountDestination.Profile -> ProfileScreen(pal, viewModel, onBack)
                is AccountDestination.SettingsHub -> SettingsHubScreen(pal, viewModel, onBack)
                is AccountDestination.SettingsPage -> SettingsPageScreen(pal, viewModel, dest.page, onBack)
                is AccountDestination.Backup -> BackupScreen(pal, viewModel, onBack)
                is AccountDestination.Restore -> RestoreScreen(pal, viewModel, onBack)
                is AccountDestination.Downloads -> DownloadsScreen(pal, viewModel, onBack)
                is AccountDestination.Updater -> UpdaterScreen(pal, viewModel, onBack)
            }
        }
    }
}
