package app.netlify.zaynplay.ui.account

import android.widget.Toast
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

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
    val stateState = viewModel.uiState.collectAsState()
    val toast by remember { derivedStateOf { stateState.value.toast } }
    val backStack by remember { derivedStateOf { stateState.value.backStack } }
    val dark = isSystemInDarkTheme()
    val pal = if (dark) AccountDarkPalette else AccountLightPalette
    val context = LocalContext.current

    LaunchedEffect(toast) {
        if (toast != null) {
            Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
            viewModel.consumeToast()
        }
    }

    val dest = backStack.lastOrNull()
    if (dest == null) {
        Box(modifier = Modifier.fillMaxSize().background(pal.gradientBgBrush()))
        return
    }

    val onBack: () -> Unit = {
        if (!viewModel.popBack()) {
            // (Phase 5A) At the boot-login root, Back must NEVER take a
            // signed-out user Home: MainActivity double-backs to exit
            // (AccountNav.ExitApp). Any other Account root still goes
            // Home, as before.
            if (viewModel.bootLoginMode || viewModel.profileGateMode) {
                viewModel.onNavigate(AccountNav.ExitApp)
            } else {
                viewModel.goHome()
            }
        }
    }

    // (v2.1.29 P1) Screen transition: fade 180ms + 12dp slide,
    // direction from the back-stack size delta (push vs pop).
    var prevStackSize by remember { mutableStateOf(backStack.size) }
    val forward = backStack.size >= prevStackSize
    LaunchedEffect(backStack.size) { prevStackSize = backStack.size }
    val slidePx = with(LocalDensity.current) { 12.dp.roundToPx() }
    Column(modifier = Modifier.fillMaxSize().background(pal.gradientBgBrush())) {
        Box(modifier = Modifier.weight(1f)) {
            AnimatedContent(
                targetState = dest,
                transitionSpec = {
                    val dir = if (forward) 1 else -1
                    (fadeIn(tween(240, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) + slideInHorizontally(tween(240, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) { dir * slidePx }) togetherWith
                        (fadeOut(tween(160, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) + slideOutHorizontally(tween(160, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) { -dir * slidePx })
                },
                label = "accountDest",
            ) { target ->
                when (target) {
                    is AccountDestination.Login -> LoginScreen(pal, viewModel, onBack)
                    is AccountDestination.Otp -> OtpScreen(pal, viewModel, onBack)
                    is AccountDestination.Profile -> ProfileScreen(pal, viewModel, onBack)
                    is AccountDestination.SettingsHub -> SettingsHubScreen(pal, viewModel, onBack)
                    is AccountDestination.SettingsPage -> SettingsPageScreen(pal, viewModel, target.page, onBack)
                    is AccountDestination.Backup -> BackupScreen(pal, viewModel, onBack)
                    is AccountDestination.Restore -> RestoreScreen(pal, viewModel, onBack)
                    is AccountDestination.Downloads -> DownloadsScreen(pal, viewModel, onBack)
                    is AccountDestination.Updater -> UpdaterScreen(pal, viewModel, onBack)
                    is AccountDestination.WhoIsWatching ->
                        WhoIsWatchingScreen(pal, viewModel, onBack)
                    is AccountDestination.Profiles ->
                        WhoIsWatchingScreen(pal, viewModel, onBack, fromSettings = true)
                    is AccountDestination.ManageProfiles ->
                        ProfilesScreen(pal, viewModel, onBack)
                    is AccountDestination.ProfileEdit ->
                        ProfileEditScreen(pal, viewModel, target.id, onBack)
                    is AccountDestination.ProfilePin ->
                        ProfilePinScreen(pal, viewModel, target.id, target.action, onBack)
                }
            }
        }
    }
}
