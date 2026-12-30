package com.mero.ui.components

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

private val FADE_IN = 12.dp
private val FADE_OUT = 28.dp

/**
 * Scrolls a line too long for its place, melting away at both ends instead of being cut off. A line that fits is left alone.
 * The left fade lies in the 12 dp before the text, so the first letter is whole while the line rests: leave that much room there.
 */
@Composable
fun Modifier.fadingMarquee(iterations: Int = Int.MAX_VALUE): Modifier {
    var scrolls by remember { mutableStateOf(false) }
    return this
        .layout { measurable, constraints ->
            val lead = FADE_IN.roundToPx()
            val line = measurable.measure(constraints.offset(horizontal = lead))
            val width = constraints.constrainWidth(line.width - lead)
            layout(width, line.height) { line.place(-lead, 0) }
        }
        .graphicsLayer {
            compositingStrategy = if (scrolls) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        }
        .drawWithContent {
            drawContent()
            if (scrolls) {
                val brush = Brush.horizontalGradient(
                    0f to Color.Transparent,
                    FADE_IN.toPx() / size.width to Color.Black,
                    1f - FADE_OUT.toPx() / size.width to Color.Black,
                    1f to Color.Transparent,
                )
                drawRect(brush, blendMode = BlendMode.DstIn)
            }
        }
        .layout { measurable, constraints ->
            val line = measurable.measure(constraints)
            // The marquee takes all the room there is only when its line needs it.
            scrolls = measurable.maxIntrinsicWidth(line.height) > constraints.maxWidth
            layout(line.width, line.height) { line.place(0, 0) }
        }
        .basicMarquee(iterations = iterations)
        .padding(start = FADE_IN)
}
