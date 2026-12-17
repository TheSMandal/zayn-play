package app.netlify.zaynplay.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * (TEST Liquid Glass UI — preview v6 material, exact CSS values.)
 * Preview .g: linear-gradient(135deg, rgba(255,255,255,.30),
 * rgba(255,255,255,.10) 45%, rgba(255,255,255,.18));
 * backdrop blur(20px) saturate(200%); inset specular rims
 * (top .65, bottom .16, left .25) + drop shadow.
 * Dim Light .g: .50/.24/.37, rims .9 / rgba(20,24,40,.06) / .4.
 * Compose has no backdrop-filter, so the material is drawn as
 * the same translucent gradient + specular rim over the themed
 * wallpaper (GlassWallpaper), whose saturated radial glows are
 * what shows through the glass — visually the preview's effect.
 */
fun glassBrush(forceDark: Boolean = false): Brush {
    // (TEST fix, owner screenshots 2026-12-17) Compose has no
    // backdrop blur, so translucent-white-only glass was nearly
    // invisible over posters: navbar icons/labels unreadable and
    // the drop shadow showed THROUGH cards as an offset inner
    // rectangle. The material now carries a near-opaque themed
    // base (dark: bg3->bg1->bg2; dim: white->bg1->bg2) with the
    // specular rim on top — still glass-tinted, always readable.
    val t = GlassThemes.effective(forceDark)
    return if (t.dark) Brush.linearGradient(
        0f to t.bg3.copy(alpha = 0.92f),
        0.45f to t.bg1.copy(alpha = 0.95f),
        1f to t.bg2.copy(alpha = 0.97f),
        start = Offset.Zero, end = Offset.Infinite,
    ) else Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.94f),
        0.45f to t.bg1.copy(alpha = 0.95f),
        1f to t.bg2.copy(alpha = 0.96f),
        start = Offset.Zero, end = Offset.Infinite,
    )
}

/** Stronger sheet glass (preview .sheet / dim sheet gradient). */
fun glassSheetBrush(forceDark: Boolean = false): Brush {
    val t = GlassThemes.effective(forceDark)
    return if (t.dark) Brush.linearGradient(
        listOf(Color(0xFF2A2E3E).copy(alpha = 0.92f), Color(0xFF14161F).copy(alpha = 0.94f)),
        start = Offset.Zero, end = Offset.Infinite,
    ) else Brush.linearGradient(
        listOf(Color(0xFFEEF1F8).copy(alpha = 0.88f), Color(0xFFDEE3EE).copy(alpha = 0.82f)),
        start = Offset.Zero, end = Offset.Infinite,
    )
}

fun glassRimBrush(forceDark: Boolean = false): Brush {
    val t = GlassThemes.effective(forceDark)
    return if (t.dark) Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 0.65f), Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.16f)),
    ) else Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 0.90f), Color.White.copy(alpha = 0.45f), Color(0xFF141824).copy(alpha = 0.08f)),
    )
}

/** The preview glass surface: shadow + translucent gradient +
 *  specular rim + top inner highlight. Use for every card, chip,
 *  grouped list, search field, button and bar. */
fun Modifier.glassSurface(
    shape: Shape,
    elevation: Dp = 14.dp,
    forceDark: Boolean = false,
): Modifier = this
    .shadow(elevation, shape, clip = false)
    .clip(shape)
    .background(glassBrush(forceDark), shape)
    .border(1.dp, glassRimBrush(forceDark), shape)
    .drawWithContent {
        drawContent()
        // inset 0 1px 0 specular top edge
        drawLine(
            color = Color.White.copy(alpha = if (GlassThemes.effective(forceDark).dark) 0.55f else 0.85f),
            start = Offset(size.width * 0.08f, 1f),
            end = Offset(size.width * 0.92f, 1f),
            strokeWidth = 1.5f,
        )
    }

/** Ink-filled selected surface (preview .pchip.on / .primarybtn /
 *  libseg thumb: background var(--ink), color var(--onink)). */
fun Modifier.inkSurface(shape: Shape, elevation: Dp = 10.dp): Modifier = this
    .shadow(elevation, shape, clip = false)
    .clip(shape)
    .background(GlassThemes.current.ink, shape)
    .border(1.dp, Color.White.copy(alpha = 0.35f), shape)

/** Accent gradient surface (avatar, premium pill, progress). */
fun Modifier.accentSurface(shape: Shape, elevation: Dp = 10.dp): Modifier = this
    .shadow(elevation, shape, clip = false)
    .clip(shape)
    .background(
        Brush.linearGradient(
            listOf(GlassThemes.current.accent1, GlassThemes.current.accent2),
            start = Offset.Zero, end = Offset.Infinite,
        ),
        shape,
    )
    .border(1.dp, Color.White.copy(alpha = 0.45f), shape)

/**
 * Preview wallpaper: saturated radial glows (accent top-right,
 * accent2 left, glow bottom) over the theme's linear base.
 * Drawn behind every screen; glass surfaces float over it.
 */
@Composable
fun GlassWallpaper(modifier: Modifier = Modifier) {
    val t = GlassThemes.current
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(listOf(t.bg1, t.bg2)),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(t.accent1.copy(alpha = if (t.dark) 0.42f else 0.55f), Color.Transparent),
                center = Offset(size.width * 0.88f, -size.height * 0.04f),
                radius = size.width * 1.05f,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(t.accent2.copy(alpha = if (t.dark) 0.36f else 0.42f), Color.Transparent),
                center = Offset(-size.width * 0.08f, size.height * 0.48f),
                radius = size.width * 0.98f,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(t.bg3.copy(alpha = if (t.dark) 0.55f else 0.45f), Color.Transparent),
                center = Offset(size.width * 0.78f, size.height * 1.06f),
                radius = size.width * 1.0f,
            ),
        )
        // screenwrap sheen: linear-gradient(115deg, white .14, transparent 32%)
        drawRect(
            brush = Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.10f),
                0.32f to Color.Transparent,
                start = Offset.Zero,
                end = Offset(size.width, size.height * 0.6f),
            ),
        )
    }
}

/** Spring used across the preview: cubic-bezier(.34,1.4,.64,1). */
val GlassSpring = CubicBezierEasing(0.34f, 1.4f, 0.64f, 1f)

/**
 * Preview floating Liquid Glass tab bar, exact: left/right 16,
 * bottom 22, height 68, radius 999, glass material; sliding
 * bubble (top/bottom/left 5, white gradient .42->.16 dark /
 * .95->.55 dim, specular rim) spring 650ms; icon 23dp scale
 * 1.14 selected, label 9.5sp semibold, selected ink / muted sub.
 * [icon] receives (index, fg colour, selected).
 */
@Composable
fun LiquidGlassTabBar(
    selectedIndex: Int,
    labels: List<String>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (Int, Color, Boolean) -> Unit,
) {
    val t = GlassThemes.current
    val slide = remember { Animatable(ZaynNavbarSlide.lastIndex.toFloat()) }
    LaunchedEffect(selectedIndex) {
        if (slide.value != selectedIndex.toFloat()) {
            slide.animateTo(selectedIndex.toFloat(), tween(650, easing = GlassSpring))
        }
        ZaynNavbarSlide.lastIndex = selectedIndex
    }
    Box(
        modifier = modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().height(68.dp)
                .glassSurface(RoundedCornerShape(999.dp), elevation = 22.dp)
                .padding(5.dp),
        ) {
            val slot = maxWidth / labels.size
            val bubbleBrush = if (t.dark) Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0.98f), Color.White.copy(alpha = 0.88f)),
            ) else Brush.verticalGradient(
                listOf(t.ink.copy(alpha = 0.98f), t.ink.copy(alpha = 0.90f)),
            )
            Box(
                modifier = Modifier.width(slot).fillMaxHeight()
                    .offset(x = slot * slide.value)
                    .shadow(10.dp, RoundedCornerShape(999.dp), clip = false)
                    .clip(RoundedCornerShape(999.dp))
                    .background(bubbleBrush, RoundedCornerShape(999.dp))
                    .border(1.dp, glassRimBrush(), RoundedCornerShape(999.dp)),
            )
            Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                labels.forEachIndexed { i, label ->
                    val selected = i == selectedIndex
                    val fg by animateColorAsState(
                        // Selected sits on the solid bubble (white in
                        // dark -> onInk; ink in dim -> white);
                        // unselected is full ink at 82% so it stays
                        // readable over any poster (owner screenshot).
                        when {
                            selected && t.dark -> t.onInk
                            selected -> Color.White
                            else -> t.ink.copy(alpha = 0.82f)
                        },
                        tween(350), label = "glassNavFg",
                    )
                    val scale by animateFloatAsState(
                        if (selected) 1.14f else 1f,
                        tween(550, easing = GlassSpring), label = "glassNavScale",
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onSelect(i) },
                    ) {
                        Box(
                            modifier = Modifier.graphicsLayer(
                                scaleX = scale, scaleY = scale,
                                translationY = if (selected) -2f else 0f,
                            ),
                        ) { icon(i, fg, selected) }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            label, color = fg, fontSize = 10.sp, lineHeight = 12.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                        )
                    }
                }
            }
        }
    }
}
