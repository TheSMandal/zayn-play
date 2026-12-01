package app.netlify.zaynplay.ui.player

import androidx.compose.runtime.Composable

/**
 * (Phase 5B native Player) System controls, ported from Nuvio's
 * PlayerSystemControls.kt. On Android, EnterImmersivePlayerMode is a
 * no-op in Nuvio — Zayn's MainActivity already owns fullscreen /
 * immersive / orientation, and that code is UNCHANGED. PiP is in
 * PlayerPictureInPicture.kt; the isInPictureInPicture flag lives in the
 * ViewModel and is pushed by MainActivity's
 * onPictureInPictureModeChanged.
 */
@Composable
internal fun EnterImmersivePlayerMode() {
    // No-op on Android, exactly as in Nuvio.
}
