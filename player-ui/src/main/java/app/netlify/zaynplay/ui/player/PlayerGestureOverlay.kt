package app.netlify.zaynplay.ui.player

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * (Phase 5B native Player) Gesture feedback, ported VERBATIM from Nuvio's
 * PlayerGestureOverlay.kt (only the string-resource reads became
 * PlayerStrings literals, and themePalette.accentBrush() became
 * ZaynPlayerTokens.accentBrush()).
 *
 * Indicator side — the user-confirmed rule (2026-12-01 ~22:35 IST,
 * "Nuvio-র মতোই থাকুক"): the indicator shows on the SAME side as the
 * swipe. Brightness (left-edge swipe) → Alignment.CenterStart (LEFT);
 * volume (right-edge swipe) → Alignment.CenterEnd (RIGHT). The old
 * opposite-side rule stays true ONLY for the WebView fallback player.
 */
internal enum class GestureFeedbackIcon {
    Speed,
    Brightness,
    Volume,
    VolumeMuted,
    SeekForward,
    SeekBackward,
}

internal data class GestureFeedbackState(
    val message: String? = null,
    val icon: GestureFeedbackIcon = GestureFeedbackIcon.Speed,
    val isDanger: Boolean = false,
    val secondaryMessage: String? = null,
    val secondaryMessageColor: Color? = null,
    val level: Float? = null,
)

@Composable
internal fun PlayerGestureOverlay(
    currentFeedback: GestureFeedbackState?,
    renderedFeedback: GestureFeedbackState?,
    useLegacyLayout: Boolean,
    horizontalSafePadding: Dp,
    horizontalPadding: Dp,
) {
    AnimatedVisibility(
        visible = currentFeedback != null,
        enter = fadeIn(tween(140, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))),
        exit = fadeOut(tween(120, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (useLegacyLayout) {
                renderedFeedback?.let { feedback ->
                    GestureFeedbackPill(
                        feedback = feedback,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.safeContent.only(WindowInsetsSides.Top))
                            .padding(horizontal = horizontalSafePadding)
                            .padding(top = 40.dp),
                    )
                }
            } else {
                (currentFeedback ?: renderedFeedback)?.let { feedback ->
                    PlayerGestureFeedback(
                        feedback = feedback,
                        horizontalSafePadding = horizontalSafePadding,
                        horizontalPadding = horizontalPadding,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerGestureFeedback(
    feedback: GestureFeedbackState,
    horizontalSafePadding: Dp,
    horizontalPadding: Dp,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            when (feedback.icon) {
                GestureFeedbackIcon.Brightness, GestureFeedbackIcon.Volume, GestureFeedbackIcon.VolumeMuted -> {
                    val isBrightness = feedback.icon == GestureFeedbackIcon.Brightness
                    val description = if (isBrightness) PlayerStrings.BRIGHTNESS else PlayerStrings.VOLUME
                    val level = feedback.level?.coerceIn(0f, 1f) ?: 0f
                    val trackHeight = minOf(maxHeight / 4, 104.dp)
                    // (v2.1.42) Smooth HUD: the bar AND the percent
                    // follow the same short animation, so brightness /
                    // volume drags glide instead of jumping in steps.
                    val animatedLevel = animateFloatAsState(level, tween(90), label = "playerGestureLevel")
                    val percent = (animatedLevel.value * 100f).roundToInt()
                    Column(
                        modifier = Modifier
                            // SAME side as the swipe (Nuvio verbatim):
                            // brightness LEFT, volume RIGHT.
                            .align(if (isBrightness) Alignment.CenterStart else Alignment.CenterEnd)
                            .padding(horizontal = horizontalSafePadding + 8.dp)
                            // (v2.1.42 Smoked Black) HUD pill: black
                            // 48% glass, white 24% border, icon + %
                            // above the level bar, like the preview.
                            .clip(RoundedCornerShape(16.dp))
                            .background(ZaynPlayerTokens.glassBrush())
                            .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                            .width(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = when {
                                isBrightness -> Icons.Outlined.Brightness6
                                feedback.icon == GestureFeedbackIcon.VolumeMuted ->
                                    Icons.AutoMirrored.Outlined.VolumeOff
                                else -> Icons.AutoMirrored.Outlined.VolumeUp
                            },
                            contentDescription = description,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = percent.toString(),
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 8f),
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .semantics {
                                    contentDescription = description
                                    progressBarRangeInfo = ProgressBarRangeInfo(level, 0f..1f)
                                }
                                .width(6.dp)
                                .height(trackHeight)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color.White.copy(alpha = 0.18f)),
                        ) {
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .fillMaxHeight()
                                    .graphicsLayer {
                                        scaleY = animatedLevel.value
                                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                                    }
                                    .background(ZaynPlayerTokens.accentBrush()),
                            )
                        }
                    }
                }
                GestureFeedbackIcon.Speed, GestureFeedbackIcon.SeekForward, GestureFeedbackIcon.SeekBackward -> {
                    val message = feedback.message.orEmpty()
                    val secondaryMessage = feedback.secondaryMessage
                    val shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 8f)
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.safeContent.only(WindowInsetsSides.Top))
                            .padding(horizontal = horizontalSafePadding + horizontalPadding)
                            .padding(top = 40.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(ZaynPlayerTokens.glassBrush())
                            .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(24.dp))
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = message,
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                                shadow = shadow,
                            ),
                        )
                        secondaryMessage?.let {
                            Text(
                                text = it,
                                color = feedback.secondaryMessageColor ?: Color.White,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    shadow = shadow,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}
