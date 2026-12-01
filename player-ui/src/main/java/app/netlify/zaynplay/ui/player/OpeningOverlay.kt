package app.netlify.zaynplay.ui.player

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.PosterImage

/**
 * (Phase 5B native Player) The loading ("Starting stream") overlay,
 * ported from Nuvio's OpeningOverlay.kt. The literal "Starting stream…"
 * is Nuvio's string resource player_loading_starting
 * (strings.xml:1758) — PlayerStrings.LOADING_STARTING. Adaptations:
 * artwork/logo used Coil AsyncImage in Nuvio; this host has no Coil,
 * so the artwork is drawn with :home-ui's PosterImage instead — the
 * codebase's proven poster loader (OkHttp + BitmapFactory, disk +
 * memory cache; the poster is usually already cached from
 * Details/Home, so it appears at once). Title text is always shown
 * on top of the photo (same pulse/fade, same layout, same 700 ms
 * fade-in + 400 ms delay, same 2 s pulse).
 * LocalVerticalBarPadding is gone (24.dp padding instead).
 * (v2.1.23) Reference layout ('The Narmada Story' loading screen):
 * content poster FULL-BLEED + dark scrim, title big and centred,
 * loading message small and centred directly below the title, back
 * arrow top-right in a dark circle, NO watermark on loading.
 * (v2.1.23 exact-match pass vs the APPROVED preview
 * cloud/player-loading-smoky-noir.html, user-approved 2026-12-02
 * ~04:46 IST): scrim is the preview's vertical gradient
 * #0A0A0F .25 @ 0% -> .55 @ 55% -> .78 @ 100%; title 30sp
 * landscape / 24sp portrait, line-height 1.15, shadow
 * 0 2px 18px rgba(0,0,0,.6); message 14sp, white .75, 12dp
 * below the title, letter-spacing .4sp; back button 44dp,
 * top 14dp / right 14dp from the safe edge, bg rgba(0,0,0,.45),
 * 1px white .20 border, 24dp glyph; centre block is title +
 * message ONLY (the preview has no progress element, so the
 * progress bar was removed; the pulse scale + fade-in stay).
 */
@Composable
internal fun OpeningOverlay(
    artwork: String?,
    logo: String?,
    title: String?,
    onBack: () -> Unit,
    horizontalSafePadding: Dp,
    modifier: Modifier = Modifier,
    message: String? = null,
    progress: Float? = null,
) {
    val contentAlpha by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(durationMillis = 700, delayMillis = 400, easing = LinearEasing),
        label = "openingOverlayContentAlpha",
    )
    val pulse = rememberInfiniteTransition(label = "openingOverlayContentPulse")
    val contentScale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "openingOverlayContentScale",
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // (v2.1.23) Content poster FULL-BLEED behind everything
        // (reference layout): the artwork URL arrives via
        // runtime.artworkUrl, set at play start before loading
        // (MainActivity.enterNativePlayer → setMetadata, poster from
        // the play params). Cover-crop fills the whole screen; the
        // dark scrim keeps the white title/message readable. Null or
        // blank artwork → plain black background, as before.
        if (!artwork.isNullOrBlank()) {
            PosterImage(
                url = artwork,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            // (v2.1.23 exact-match vs approved preview) Vertical
            // gradient scrim #0A0A0F .25 @ 0% -> .55 @ 55% ->
            // .78 @ 100% (was a uniform Black 0.55 scrim).
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0xFF0A0A0F).copy(alpha = 0.25f),
                            0.55f to Color(0xFF0A0A0F).copy(alpha = 0.55f),
                            1.0f to Color(0xFF0A0A0F).copy(alpha = 0.78f),
                        ),
                    ),
            )
        }

        // (v2.1.23 exact-match vs approved preview) Title size by
        // ORIENTATION, not by width bucket: landscape 30sp,
        // portrait 24sp (was <600dp -> 30sp, >=600dp -> 42sp, so
        // a landscape phone showed 42sp against the preview's 30px).
        val isLandscape = maxWidth > maxHeight
        val titleFontSize = if (isLandscape) 30.sp else 24.sp

        PlayerBackButton(
            onClick = onBack,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.safeContent.only(WindowInsetsSides.Top))
                .padding(top = 14.dp, start = horizontalSafePadding, end = horizontalSafePadding + 14.dp)
                .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape),
            containerColor = Color.Black.copy(alpha = 0.45f),
            contentColor = Color.White,
            buttonSize = 44.dp,
            iconSize = 24.dp,
            contentDescription = PlayerStrings.CLOSE_PLAYER,
        )

        // (v2.1.23) The approved preview has no progress element
        // (centre block = title + message only), so the `progress`
        // param is accepted for API compatibility but not drawn.
        Layout(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            content = {
                Box(contentAlignment = Alignment.Center) {
                    if (!title.isNullOrBlank()) {
                        Text(
                            text = title,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            style = MaterialTheme.typography.displayMedium.copy(
                                fontSize = titleFontSize,
                                // Approved preview, exact: line-height
                                // 1.15 + text-shadow 0 2px 18px
                                // rgba(0,0,0,.6).
                                lineHeight = titleFontSize * 1.15f,
                                fontWeight = FontWeight.ExtraBold,
                                shadow = Shadow(
                                    color = Color.Black.copy(alpha = 0.6f),
                                    offset = Offset(0f, 2f),
                                    blurRadius = 18f,
                                ),
                            ),
                            modifier = Modifier
                                .graphicsLayer {
                                    alpha = contentAlpha
                                    scaleX = contentScale
                                    scaleY = contentScale
                                },
                        )
                    } else {
                        PlayerLoadingIndicator(
                            modifier = Modifier.size(54.dp),
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Crossfade(
                        targetState = message?.takeIf { it.isNotBlank() },
                        animationSpec = tween(260),
                        label = "openingLoadingMessage",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp),
                    ) { loadingMessage ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (loadingMessage != null) {
                                Text(
                                    text = loadingMessage,
                                    // Approved preview, exact: 14sp,
                                    // white .75, letter-spacing .4sp
                                    // (was labelMedium 12sp, white .72).
                                    color = Color.White.copy(alpha = 0.75f),
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Normal,
                                        letterSpacing = 0.4.sp,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
            val artworkContent = measurables[0].measure(looseConstraints)
            val artworkTop = (constraints.maxHeight - artworkContent.height) / 2
            val statusTop = artworkTop + artworkContent.height
            val statusContent = measurables[1].measure(
                looseConstraints.copy(maxHeight = constraints.maxHeight - statusTop),
            )
            layout(constraints.maxWidth, constraints.maxHeight) {
                artworkContent.placeRelative((constraints.maxWidth - artworkContent.width) / 2, artworkTop)
                statusContent.placeRelative((constraints.maxWidth - statusContent.width) / 2, statusTop)
            }
        }
    }
}
