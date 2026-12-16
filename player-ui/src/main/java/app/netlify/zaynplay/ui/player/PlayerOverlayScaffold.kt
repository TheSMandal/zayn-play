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
 * (v2.1.29, owner order 2026-12-16) Panels present from the CENTER:
 * fade + slight scale-up from center on open, fade + scale-down on
 * close — smooth both ways, no abrupt pop-in, no left/right slide.
 * The scrim is a uniform dim (the old left-dark gradient made panels
 * feel left-anchored). Cheap transforms only — no full-screen blur,
 * so low-end phones stay smooth.
 */
@Composable
internal fun PlayerOverlayScaffold(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    overlayTint: Color = Color.Black.copy(alpha = 0.34f),
    contentPadding: PaddingValues = PaddingValues(),
    content: @Composable BoxScope.() -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        // (v2.1.42 owner pick, preview Design 3 "Smoked Black"
        // anim-rise) Popups rise smoothly from slightly below with a
        // fade + gentle scale, and sink back the same way on close.
        enter = fadeIn(tween(200, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) + scaleIn(
            initialScale = 0.96f,
            animationSpec = tween(280, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)),
        ) + slideInVertically(
            initialOffsetY = { it / 14 },
            animationSpec = tween(280, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)),
        ),
        exit = fadeOut(tween(150, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) + scaleOut(
            targetScale = 0.97f,
            animationSpec = tween(180, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)),
        ) + slideOutVertically(
            targetOffsetY = { it / 18 },
            animationSpec = tween(180, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)),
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
                    .drawWithCache {
                        val verticalGradient = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0f to Color.Black.copy(alpha = 0.45f),
                                0.5f to Color.Black.copy(alpha = 0.30f),
                                1f to Color.Black.copy(alpha = 0.45f),
                            ),
                        )
                        onDrawBehind {
                            if (overlayTint.alpha > 0f) drawRect(overlayTint)
                            drawRect(verticalGradient)
                        }
                    }
                    .padding(contentPadding),
                content = content,
            )
        }
    }
}
