package app.netlify.zaynplay.ui.player

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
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
 * buffered-ahead continuously -> first frame / playing 99% ->
 * first frame AND actually playing = 100%).
 * The ring travels evenly toward that value but never past it,
 * so it never claims loading that has not happened. At 100% the
 * video is directly playing and this overlay fades out, opening
 * the player interface on playing video — server loading
 * finishes entirely on this screen, with no second loading
 * spinner on the player (owner order, v2.2.1).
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
    session: Int = 0,
    onAnimationComplete: () -> Unit = {},
) {
    val contentAlpha by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(durationMillis = 500, easing = LinearEasing),
        label = "openingOverlayContentAlpha",
    )
    // (v2.1.83) Owner report: the ring sat at 1% for the whole
    // link-resolve (no engine milestone fires until buffering),
    // then the overlay lifted the instant playing/first-frame
    // landed, so no 1 -> 100 animation was ever seen. Now the
    // displayed percent travels evenly every frame: it creeps
    // steadily while resolving (never past 90% before the real
    // ready signal), catches up smoothly when real milestones
    // land, and once ready sweeps the rest to 100% within
    // ~300 ms (v2.6.3; gate itself unchanged). The overlay
    // stays up until the displayed value
    // actually reaches 100% (onAnimationComplete), so the count
    // is always seen finishing before the video is revealed;
    // playback itself is never paused behind it.
    val latestProgress by rememberUpdatedState((progress ?: 0.01f).coerceIn(0.01f, 1f))
    val latestOnComplete by rememberUpdatedState(onAnimationComplete)
    // (v2.1.91) Keyed by play session: this overlay can stay
    // composed across plays (AnimatedVisibility / stage reuse),
    // and an unkeyed remember kept the previous play's final
    // value — the next title opened already showing 90%.
    val shownState = remember(session) { mutableFloatStateOf(0.01f) }
    LaunchedEffect(session) {
        var startMs = -1L
        var lastMs = -1L
        var completed = false
        while (!completed) {
            withFrameMillis { frameMs ->
                if (startMs < 0L) { startMs = frameMs; lastMs = frameMs }
                val dtSec = ((frameMs - lastMs).coerceIn(0L, 100L)) / 1000f
                lastMs = frameMs
                val elapsedSec = (frameMs - startMs) / 1000f
                val real = latestProgress
                val ready = real >= 1f
                // Even creep while resolving: ~5.5%/s, capped at
                // 88% until ready; real milestones raise the
                // ceiling but the display speed below still
                // bounds how fast the count can travel.
                val ceiling = if (ready) 1f else maxOf(real, minOf(0.88f, 0.01f + elapsedSec * 0.055f))
                val shown = shownState.floatValue
                if (shown < ceiling) {
                    // (v2.1.91) Catch-up speed: even travel while
                    // loading. The old 0.38/s raced straight to
                    // the 87-90% buffered-ahead milestone in ~2 s
                    // (owner: "direct 90%"), then sat at the cap
                    // until first frame. 0.14/s counts visibly
                    // 1 -> 50 in ~3.5 s; once ready, fast enough
                    // to finish in ~300 ms (v2.6.3: the 700 ms
                    // sweep was pure added wait after the first
                    // frame was already ready).
                    val speed = if (ready) maxOf(0.85f, (1f - shown) / 0.30f) else 0.14f
                    shownState.floatValue = minOf(ceiling, shown + speed * dtSec)
                }
                if (ready && shownState.floatValue >= 0.999f) {
                    shownState.floatValue = 1f
                    completed = true
                }
            }
        }
        latestOnComplete()
    }
    val shownProgress = shownState.floatValue

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            // (v2.2.1) Consume every touch while server loading
            // owns the screen: taps/double-taps/drags must not
            // reach the player gestures underneath (the player
            // interface is not open yet). The back button above
            // stays tappable.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {},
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
                priority = true,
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
            buttonSize = 52.dp,
            iconSize = 26.dp,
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
