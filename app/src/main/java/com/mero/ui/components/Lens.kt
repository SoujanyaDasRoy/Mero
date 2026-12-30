package com.mero.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp

/**
 * A lens over [behind], soft and in richer colours, with [labels] on top of it in [accent] and a little larger. It shows the
 * page itself and not the bar it lies on, so it reads as a hole of clear colour in the frost. Its middle is flat; in the last
 * 10 dp what is under it curves round the edge and comes apart into its colours. [press] is how far it is lifted, 0 to 1.
 *
 * The lens of Square's tab bar (github.com/Lelonio/Square, GPL-3.0): its sizes, and the refraction shader it has from
 * AndroidLiquidGlass (github.com/Kyant0/AndroidLiquidGlass, Copyright 2025 Kyant, Apache-2.0), changed here to add the
 * pinch and the rim light. See LICENSES/ANDROID-THIRD-PARTY.md.
 *
 * Bending needs Android 13; below that it only magnifies.
 */
@Composable
fun Modifier.lens(behind: Backdrop, labels: Backdrop, shape: Shape, accent: Color, press: () -> Float): Modifier {
    val glass = rememberGraphicsLayer()
    val page = rememberGraphicsLayer()
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    var at by remember { mutableStateOf(Offset.Zero) }
    val shader = remember { if (Build.VERSION.SDK_INT >= 33) RuntimeShader(LENS) else null }
    val tinted = remember(accent) { Paint().apply { colorFilter = ColorFilter.tint(accent) } }
    return onGloballyPositioned { at = it.positionInRoot() }
        .clip(shape)
        .drawWithCache {
            val press = press()
            if (Build.VERSION.SDK_INT >= 33 && shader != null) {
                shader.setFloatUniform("size", size.width, size.height)
                shader.setFloatUniform("height", 10.dp.toPx() * press.coerceAtLeast(0.01f))
                shader.setFloatUniform("amount", 14.dp.toPx() * press)
                shader.setFloatUniform("press", press)
                shader.setFloatUniform("line", 1.dp.toPx())
                glass.renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
            }
            if (Build.VERSION.SDK_INT >= 31) {
                page.renderEffect = BlurEffect(6.dp.toPx(), 6.dp.toPx(), TileMode.Clamp)
            }
            page.colorFilter = ColorFilter.colorMatrix(
                ColorMatrix().apply {
                    setToSaturation(if (light) 1.5f else 1.9f)
                    // Dark enough for white icons over a white cover, or pale enough for dark ones over a black cover.
                    timesAssign(ColorMatrix().apply { setToScale(0.62f, 0.62f, 0.62f, 1f) })
                    if (light) for (channel in 0..2) this[channel, 4] = 0.38f * 255f
                },
            )
            onDrawWithContent {
                page.record { translate(behind.at.x - at.x, behind.at.y - at.y) { drawLayer(behind.layer) } }
                glass.record {
                    drawLayer(page)
                    val canvas = drawContext.canvas
                    canvas.saveLayer(Rect(Offset.Zero, size), tinted)
                    scale(1f + 0.2f * press) {
                        translate(labels.at.x - at.x, labels.at.y - at.y) { drawLayer(labels.layer) }
                    }
                    canvas.restore()
                }
                drawLayer(glass)
                drawContent()
            }
        }
}

/** AGSL. RoundedRectRefractionWithDispersion from AndroidLiquidGlass, for a capsule. */
private const val LENS = """
uniform shader content;
uniform float2 size;
uniform float height; // how wide the curved rim is
uniform float amount; // how far inward its very edge looks
uniform float press;
uniform float line;

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    return length(max(cornerCoord, 0.0)) - radius + min(max(cornerCoord.x, cornerCoord.y), 0.0);
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0) + 0.00001);
    }
    float gradX = step(cornerCoord.y, cornerCoord.x);
    return sign(coord) * float2(gradX, 1.0 - gradX);
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centered = coord - halfSize;
    float radius = min(halfSize.x, halfSize.y);
    float sd = min(sdRoundedRect(centered, halfSize, radius), 0.0);
    // The middle draws in slightly, so the lens reads as one piece and not as a ring.
    float2 pinched = coord + centered * smoothstep(0.0, 1.0, length(centered / halfSize)) * 0.025 * press;
    if (-sd >= height) return content.eval(pinched);

    float x = 1.0 + sd / height;
    float d = -(1.0 - sqrt(max(1.0 - x * x, 0.0))) * amount;
    float2 grad = gradSdRoundedRect(centered, halfSize, radius);
    float2 at = mix(pinched, coord, x) + d * grad;
    float2 split = d * grad * ((centered.x * centered.y) / (halfSize.x * halfSize.y));

    half4 red = content.eval(at + split);
    half4 orange = content.eval(at + split * (2.0 / 3.0));
    half4 yellow = content.eval(at + split * (1.0 / 3.0));
    half4 green = content.eval(at);
    half4 cyan = content.eval(at - split * (1.0 / 3.0));
    half4 blue = content.eval(at - split * (2.0 / 3.0));
    half4 purple = content.eval(at - split);
    half4 c;
    c.r = (red.r + orange.r + yellow.r) / 3.5 + purple.r / 7.0;
    c.g = orange.g / 7.0 + (yellow.g + green.g + cyan.g) / 3.5;
    c.b = (cyan.b + blue.b + purple.b) / 3.0;
    c.a = (red.a + orange.a + yellow.a + green.a + cyan.a + blue.a + purple.a) / 7.0;

    // A thin light along the edge, brightest where it faces the light at the top left and straight across from it.
    float facing = abs(dot(grad, normalize(float2(-0.6, -0.8))));
    c.rgb += half(smoothstep(line * 1.6, 0.0, -sd) * (0.12 + 0.55 * facing * facing) * press);
    return half4(min(c.rgb, half3(c.a)), c.a);
}
"""
