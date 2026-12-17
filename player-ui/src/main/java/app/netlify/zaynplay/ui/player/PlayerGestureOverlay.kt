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
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynTiles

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
                    val trackHeight = 86.dp
                    val hudCenterX = if (isBrightness) maxWidth * 0.15f else maxWidth * 0.85f
                    // (v2.1.42) Smooth HUD: the bar AND the percent
                    // follow the same short animation, so brightness /
                    // volume drags glide instead of jumping in steps.
                    val animatedLevel = animateFloatAsState(level, tween(90), label = "playerGestureLevel")
                    val percent = (animatedLevel.value * 100f).roundToInt()
                    Column(
                        modifier = Modifier
                            // SAME side as the swipe (Nuvio verbatim):
                            // brightness LEFT, volume RIGHT.
                            .align(Alignment.CenterStart)
                            .padding(start = (hudCenterX - 27.dp).coerceAtLeast(8.dp))
                            // (v2.1.42 Smoked Black) HUD pill: black
                            // 48% glass, white 24% border, icon + %
                            // above the level bar, like the preview.
                            .clip(RoundedCornerShape(24.dp))
                            .background(ZaynPlayerTokens.glassBrush())
                            .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(24.dp))
                            .padding(horizontal = 14.dp, vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // (v2.1.52) HUD icon on its Settings tile:
                        // brightness = media, volume = language.
                        // Gesture handling/position untouched.
                        if (isBrightness) {
                            ZaynIconTile(ZaynGlyph.SUN, ZaynTiles.media, size = 36.dp)
                        } else {
                            Box(
                                modifier = Modifier.size(36.dp)
                                    .playerTile(ZaynTiles.language, RoundedCornerShape(11.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (
                                        feedback.icon == GestureFeedbackIcon.VolumeMuted
                                    ) PlayerIcons.volumeMuted else PlayerIcons.volume,
                                    contentDescription = description,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .semantics {
                                    contentDescription = description
                                    progressBarRangeInfo = ProgressBarRangeInfo(level, 0f..1f)
                                }
                                .width(6.dp)
                                .height(trackHeight)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color.White.copy(alpha = 0.28f)),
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
                                    .background(playerTileBrush(if (isBrightness) ZaynTiles.media else ZaynTiles.language)),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "$percent%",
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 8f),
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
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
                            .padding(top = 16.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(ZaynPlayerTokens.glassBrush())
                            .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ZaynIconTile(
                            if (feedback.icon == GestureFeedbackIcon.Speed) {
                                ZaynGlyph.CLOCK
                            } else {
                                ZaynGlyph.PLAY
                            },
                            ZaynTiles.playback, size = 28.dp,
                        )
                        Text(
                            text = message,
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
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
