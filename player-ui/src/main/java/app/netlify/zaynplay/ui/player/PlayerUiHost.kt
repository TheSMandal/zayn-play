package app.netlify.zaynplay.ui.player

import app.netlify.zaynplay.ui.home.ZaynDirection

import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy

/**
 * (Phase 5B native Player) Host: mounts the native player into
 * MainActivity's ComposeView (@+id/compose_player), mirroring
 * ProvidersUiHost.attach. The view stays GONE until MainActivity's
 * onPlayerStageRect reports the stage visible; the host itself never
 * decides visibility — MainActivity owns it (same as the TextureView).
 *
 * The gesture controller is created here from the Activity context
 * (window brightness + AudioManager) and handed to the runtime; it is
 * disposed when the view is disposed.
 *
 * Public because MainActivity (in :app) calls attach; everything it
 * mounts stays internal to this module.
 */
object PlayerUiHost {
    fun attach(
        composeView: ComposeView,
        viewModel: PlayerViewModel,
        onBack: () -> Unit,
    ) {
        composeView.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
        )
        val context = composeView.context
        val gestureController = createPlayerGestureController(context)
        viewModel.runtime.gestureController = gestureController
        composeView.setContent {
          ZaynDirection {
            ZaynPlayerScreen(
                runtime = viewModel.runtime,
                onBack = onBack,
            )
          }
        }
        composeView.addOnAttachStateChangeListener(
            object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: android.view.View) = Unit
                override fun onViewDetachedFromWindow(v: android.view.View) {
                    gestureController?.dispose()
                }
            },
        )
    }
}
