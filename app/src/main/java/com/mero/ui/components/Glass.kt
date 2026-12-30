package com.mero.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Whether the Glass look is chosen in Settings. Off, everything below draws the solid bars and cards of the Default look. */
val LocalGlass = staticCompositionLocalOf { false }

/** A card's colour: see-through in the Glass look, so the song's colours come through it. */
@Composable
fun Color.pane(): Color = if (LocalGlass.current) copy(alpha = 0.5f) else this

/** What is behind a piece of glass: a part of the screen, kept as it is drawn so the glass can draw it again. */
class Backdrop(val layer: GraphicsLayer) {
    var at by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/**
 * Keeps what this draws in [backdrop], over what [under] paints. The glass that shows it must not be inside it:
 * a picture that contains itself never finishes drawing.
 */
@Composable
fun Modifier.backdropSource(backdrop: Backdrop, under: DrawScope.() -> Unit = {}): Modifier =
    if (!LocalGlass.current) this else onGloballyPositioned { backdrop.at = it.positionInRoot() }.drawWithContent {
        backdrop.layer.record {
            under()
            this@drawWithContent.drawContent()
        }
        drawLayer(backdrop.layer)
    }

/**
 * Keeps what this draws in [backdrop] for glass to show, without drawing it itself. It reaches [spill] past its place on
 * every side, for a lens that is bigger than the glass it lies on.
 */
@Composable
fun Modifier.backdropOnly(backdrop: Backdrop, spill: Dp): Modifier = this
    .layout { measurable, constraints ->
        val more = spill.roundToPx()
        val placed = measurable.measure(Constraints.fixed(constraints.maxWidth + 2 * more, constraints.maxHeight + 2 * more))
        layout(constraints.maxWidth, constraints.maxHeight) { placed.place(-more, -more) }
    }
    .onGloballyPositioned { backdrop.at = it.positionInRoot() }
    .drawWithContent { backdrop.layer.record { this@drawWithContent.drawContent() } }

/**
 * What scrolls up under a top bar [bar] high melts into it: it blurs first, then its colours thin out, and it is gone by
 * the top edge. The fade is in the content itself and not a colour over it, so whatever is behind the page shows through.
 * Below Android 12 it only fades.
 *
 * It starts a little below the bar, so nothing sharp meets the words on it. [scrolled], 0 to 1, is how much of that there
 * is: none at the top of the page, where the first row lies right under the bar.
 */
@Composable
fun Modifier.meltUnder(bar: Dp, scrolled: () -> Float): Modifier {
    val whole = rememberGraphicsLayer()
    val sharp = rememberGraphicsLayer()
    val soft = rememberGraphicsLayer()
    // Blurred by itself and faded after: a blur over the fade would smear colour back up to the top edge.
    val blur = rememberGraphicsLayer()
    return drawWithCache {
        listOf(sharp, soft).forEach { it.compositingStrategy = CompositingStrategy.Offscreen }
        if (Build.VERSION.SDK_INT >= 31) blur.renderEffect = BlurEffect(18.dp.toPx(), 18.dp.toPx(), TileMode.Clamp)
        onDrawWithContent {
            whole.record { this@onDrawWithContent.drawContent() }
            val high = (bar.toPx() + MELT_BELOW.toPx() * scrolled()).roundToInt()
            val band = IntSize(size.width.toInt(), high)
            // One gives way to the other: both at full strength would draw see-through cards twice.
            val from = bar.toPx() * 0.92f / high
            val crisp = Brush.verticalGradient(from to Color.Transparent, 1f to Color.Black, endY = high.toFloat())
            val blurred = Brush.verticalGradient(
                0f to Color.Transparent,
                0.45f to Color.Black.copy(alpha = 0.35f),
                from to Color.Black.copy(alpha = 0.85f),
                1f to Color.Transparent,
                endY = high.toFloat(),
            )
            blur.record(size = band) { drawLayer(whole) }
            for ((layer, picture, mask) in listOf(Triple(soft, blur, blurred), Triple(sharp, whole, crisp))) {
                layer.record(size = band) {
                    drawLayer(picture)
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
                drawLayer(layer)
            }
            clipRect(top = high.toFloat()) { drawLayer(whole) }
        }
    }
}

/** How far below a bar the melting starts. */
private val MELT_BELOW = 26.dp

/** The rim of a piece of glass catching light and splitting it into colours. */
@Composable
fun Modifier.prismEdge(shape: Shape): Modifier = if (LocalGlass.current) border(1.dp, PrismRim, shape) else this

/** The line round frosted glass: plain light, brightest at the top left and the bottom right. */
private val GlassRim = Brush.linearGradient(
    0f to Color.White.copy(alpha = 0.42f),
    0.35f to Color.White.copy(alpha = 0.10f),
    0.7f to Color.White.copy(alpha = 0.08f),
    1f to Color.White.copy(alpha = 0.30f),
)

private val PrismRim = Brush.linearGradient(
    0f to Color.White.copy(alpha = 0.60f),
    0.14f to Color(0x8C6FE0FF),
    0.36f to Color.White.copy(alpha = 0.06f),
    0.66f to Color.White.copy(alpha = 0.06f),
    0.84f to Color(0x80FF7AD9),
    0.93f to Color(0x80FFD27A),
    1f to Color.White.copy(alpha = 0.45f),
)

/**
 * Glass over [behind]: frosted by [blur], bent within [rim] of its edge by up to [bend], with the colours
 * coming apart where it bends most.
 *
 * Frosted glass makes the colours behind it richer and holds their brightness in a range that suits [tint],
 * so words on it can be read whatever scrolls beneath.
 *
 * Bending needs Android 13. Below that, and where there is nothing behind, it is an almost solid [tint].
 * In the Default look it is a solid [tint] with a thin line of [edge] round it.
 */
@Composable
fun Modifier.glass(
    behind: List<Backdrop>,
    radius: Dp,
    tint: Color,
    blur: Dp = 8.dp,
    rim: Dp = 22.dp,
    bend: Dp = 18.dp,
    edge: Color = Color.Transparent,
): Modifier {
    val shape = RoundedCornerShape(radius)
    if (!LocalGlass.current) return clip(shape).background(tint.copy(alpha = 1f)).border(1.dp, edge, shape)
    val surface = if (Build.VERSION.SDK_INT >= 33 && behind.isNotEmpty()) {
        refracting(behind, shape, radius, tint, blur, rim, bend)
    } else {
        clip(shape).background(tint.copy(alpha = 0.97f))
    }
    return surface.border(0.8.dp, GlassRim, shape)
}

@RequiresApi(33)
@Composable
private fun Modifier.refracting(
    behind: List<Backdrop>,
    shape: Shape,
    radius: Dp,
    tint: Color,
    blur: Dp,
    rim: Dp,
    bend: Dp,
): Modifier {
    val glass = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    val shader = remember { RuntimeShader(GLASS) }
    return onGloballyPositioned { at = it.positionInRoot() }
        .clip(shape)
        .drawWithCache {
            val corner = minOf(radius.toPx(), size.minDimension / 2)
            shader.setFloatUniform("size", size.width, size.height)
            shader.setFloatUniform("corner", corner)
            // Never wider than half the glass, or the two sides would fold over each other.
            shader.setFloatUniform("rim", minOf(rim.toPx(), size.minDimension / 2))
            shader.setFloatUniform("bend", minOf(bend.toPx(), size.minDimension / 3))
            shader.setColorUniform("tint", tint.toArgb())
            if (tint.luminance() < 0.5f) shader.setFloatUniform("light", 1.6f, 0.10f, 0.52f)
            else shader.setFloatUniform("light", 1.5f, 0.62f, 1f)
            var effect = RenderEffect.createRuntimeShaderEffect(shader, "content")
            if (blur.toPx() > 0f) {
                effect = RenderEffect.createChainEffect(
                    effect,
                    RenderEffect.createBlurEffect(blur.toPx(), blur.toPx(), Shader.TileMode.CLAMP),
                )
            }
            glass.renderEffect = effect.asComposeRenderEffect()
            onDrawWithContent {
                glass.record {
                    behind.forEach { b -> translate(b.at.x - at.x, b.at.y - at.y) { drawLayer(b.layer) } }
                }
                drawLayer(glass)
                drawContent()
            }
        }
}

/**
 * AGSL. A rounded slab of glass: flat in the middle, curved round the edge. In the curve each pixel looks
 * further in than it sits, red less and blue more than green, and the lip catches a light from the top left.
 */
private const val GLASS = """
uniform shader content;
uniform float2 size;
uniform float corner;
uniform float rim;
uniform float bend;
uniform float3 light; // how rich the colours get, then the darkest and the brightest they may be
layout(color) uniform half4 tint;

float edge(float2 p) {
    float2 q = abs(p) - size * 0.5 + corner;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - corner;
}

half4 main(float2 xy) {
    float2 mid = size * 0.5;
    float2 p = xy - mid;
    float d = edge(p);
    float2 n = normalize(float2(
        edge(p + float2(1.0, 0.0)) - edge(p - float2(1.0, 0.0)),
        edge(p + float2(0.0, 1.0)) - edge(p - float2(0.0, 1.0))) + 0.00001);
    float t = clamp(1.0 + d / rim, 0.0, 1.0);
    float curve = 1.0 - sqrt(max(1.0 - t * t, 0.0));
    float2 at = mid + p - n * (bend * curve);
    float2 split = n * (bend * curve * 0.22);

    half4 c = content.eval(at);
    c.r = content.eval(at + split).r;
    c.b = content.eval(at - split).b;
    half grey = dot(c.rgb, half3(0.2126, 0.7152, 0.0722));
    c.rgb = clamp(mix(half3(grey), c.rgb, half(light.x)), 0.0, 1.0);
    c.rgb = half(light.y) + c.rgb * half(light.z - light.y);
    // The tint thins toward the edge, so what bends there can be seen.
    c.rgb = mix(c.rgb, tint.rgb, tint.a * (1.0 - 0.6 * curve));

    float lit = pow(t, 7.0) * (0.25 + 0.75 * abs(dot(n, normalize(float2(-0.55, -0.83)))));
    float angle = atan(n.y, n.x);
    half3 hue = half3(0.5 + 0.5 * cos(angle * 2.0 + float3(0.0, 2.1, 4.2)));
    c.rgb += mix(half3(1.0), hue, 0.3) * half(lit * 0.2);
    return c;
}
"""
