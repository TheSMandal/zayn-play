package app.netlify.zaynplay.ui.player

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * (Phase 5B native Player) Overlay scaffold, ported from Nuvio's
 * PlayerOverlayScaffold.kt. Adaptation: Nuvio installs a
 * PlatformBackHandler(enabled = visible, onBack = onDismiss) here; Zayn
 * routes Back centrally — MainActivity's onBackPressedDispatcher calls
 * PlayerViewModel.popBack(), which dismisses the topmost panel/modal
 * (same order, one place, no per-overlay handler to drift out of sync).
 *
 * (v2.1.43 owner pick) Panels present exactly like preview
 * Design 3: bottom-right popup rising from its button, no scrim.
 * Cheap transforms only — no full-screen blur, so low-end phones
 * stay smooth.
 */
@Composable
internal fun PlayerOverlayScaffold(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    overlayTint: Color = Color.Transparent,
    contentPadding: PaddingValues = PaddingValues(),
    content: @Composable BoxScope.() -> Unit,
) {
    val risePx = with(LocalDensity.current) { 70.dp.roundToPx() }
    AnimatedVisibility(
        visible = visible,
        // (v2.1.43 owner pick, preview Design 3 anim-rise) Exact
        // preview opening: opacity 0 + translateY(70px) + scale(.92)
        // -> none, .44s cubic-bezier(.16,1.1,.3,1), transform origin
        // 82% 108% (the popup grows out of its button). No scrim:
        // the preview popup floats over the video with the controls
        // and the white active button still visible.
        enter = fadeIn(tween(440, easing = CubicBezierEasing(0.16f, 1.1f, 0.3f, 1f))) + scaleIn(
            initialScale = 0.92f,
            transformOrigin = TransformOrigin(0.82f, 1.08f),
            animationSpec = tween(440, easing = CubicBezierEasing(0.16f, 1.1f, 0.3f, 1f)),
        ) + slideInVertically(
            initialOffsetY = { risePx },
            animationSpec = tween(440, easing = CubicBezierEasing(0.16f, 1.1f, 0.3f, 1f)),
        ),
        exit = fadeOut(tween(200, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) + scaleOut(
            targetScale = 0.92f,
            transformOrigin = TransformOrigin(0.82f, 1.08f),
            animationSpec = tween(200, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)),
        ) + slideOutVertically(
            targetOffsetY = { risePx },
            animationSpec = tween(200, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)),
        ),
        modifier = modifier,
    ) {
        val interactionSource = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onDismiss,
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
                content = content,
            )
        }
    }
}
