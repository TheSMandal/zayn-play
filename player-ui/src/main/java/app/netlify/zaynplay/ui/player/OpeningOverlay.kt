package app.netlify.zaynplay.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.PosterImage
import kotlin.math.roundToInt

/**
 * (v2.1.41, owner pick "1 Glass Ring Center" from the
 * zayn-play-player-loading-preview space) Player loading screen:
 * the title artwork FULL-BLEED in high resolution, the title only
 * (no "Building player…" or any other text), and below it a small
 * glass ring whose centre is fully transparent — the artwork shows
 * through — with the real loading percentage in the middle.
 *
 * The percentage is REAL: [progress] is mapped by the runtime
 * from engine signals (player open 1% -> buffering -> tracks ->
 * buffered-ahead continuously -> playing -> first frame = 100%).
 * The ring travels evenly toward that value but never past it,
 * so it never claims loading that has not happened. At 100% the
 * first frame has rendered and this overlay fades out, opening
 * the player.
 *
 * Artwork quality: PosterImage is asked for 1920px here (its card
 * default is 512px, which looked blurred stretched full-screen);
 * the scrim is lighter than before so the image stays clear, with
 * text/ring shadows keeping everything readable.
 */
@Composable
internal fun OpeningOverlay(
    artwork: String?,
    logo: String?,
    title: String?,
    onBack: () -> Unit,
    horizontalSafePadding: Dp,
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    val contentAlpha by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(durationMillis = 500, easing = LinearEasing),
        label = "openingOverlayContentAlpha",
    )
    // (v2.1.74) Even travel 1 -> 100: rate-limited linear motion
    // toward the real mapped progress (never past it, never
    // backwards except a new play's reset), so the percent counts
    // evenly instead of sitting stuck then jumping 30 points.
    // ~80%/s: a full sweep takes ~1.25 s; the final leg to 100%
    // (first frame) is capped at 450 ms so play is never delayed
    // behind the ring.
    val shownAnim = remember { Animatable(0.01f) }
    LaunchedEffect(progress) {
        val target = (progress ?: 0.01f).coerceIn(0.01f, 1f)
        if (target < shownAnim.value) {
            shownAnim.snapTo(target)
        } else {
            val dist = target - shownAnim.value
            if (dist > 0f) {
                var durationMs = (dist / 0.80f * 1000f).toInt()
                if (target >= 1f) durationMs = minOf(durationMs, 450)
                shownAnim.animateTo(
                    target,
                    tween(
                        durationMillis = durationMs.coerceIn(90, 1_600),
                        easing = LinearEasing,
                    ),
                )
            }
        }
    }
    val shownProgress = shownAnim.value

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (!artwork.isNullOrBlank()) {
            PosterImage(
                url = artwork,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                // (v2.1.41) Full-screen backdrop at high resolution,
                // not the 512px card bitmap (owner: image looked
                // blurred/melted on the loading screen).
                targetMaxPx = 1920,
            )
            // Light scrim: image stays clear, title/ring readable.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.18f),
                            0.55f to Color.Black.copy(alpha = 0.32f),
                            1.0f to Color.Black.copy(alpha = 0.55f),
                        ),
                    ),
            )
        }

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

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 24.dp)
                .graphicsLayer { alpha = contentAlpha },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    style = MaterialTheme.typography.displayMedium.copy(
                        fontSize = titleFontSize,
                        lineHeight = titleFontSize * 1.15f,
                        fontWeight = FontWeight.ExtraBold,
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.65f),
                            offset = Offset(0f, 2f),
                            blurRadius = 18f,
                        ),
                    ),
                )
                Spacer(modifier = Modifier.height(20.dp))
            }

            // Small glass ring, transparent centre: only the track,
            // the progress arc and the % are drawn — the backdrop
            // shows through the middle.
            Box(
                modifier = Modifier.size(76.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stroke = 3.dp.toPx()
                    val inset = stroke / 2f + 1.dp.toPx()
                    val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                    val topLeft = Offset(inset, inset)
                    // Glass track.
                    drawArc(
                        color = Color.White.copy(alpha = 0.28f),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke),
                    )
                    // Real-progress arc.
                    drawArc(
                        color = Color.White,
                        startAngle = -90f,
                        sweepAngle = 360f * shownProgress,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
                Text(
                    text = "${(shownProgress * 100f).roundToInt()}%",
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.7f),
                            offset = Offset(0f, 1f),
                            blurRadius = 8f,
                        ),
                    ),
                )
            }
        }
    }
}
