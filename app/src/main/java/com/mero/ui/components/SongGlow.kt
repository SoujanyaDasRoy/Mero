package com.mero.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.mero.ui.player.asPlayerBackdrop
import com.mero.ui.player.coverAccentColor

/** A cover's colour, dark or light enough that even the faintest words can be read on it. */
fun songGlow(cover: Color, dark: Boolean): Color {
    var glow = cover.asPlayerBackdrop()
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(glow.toArgb(), hsv)
    // On a light page its brightest shade: a dark one mixed with white is grey.
    glow = if (dark) Color.hsv(hsv[0], (hsv[1] * 1.3f).coerceAtMost(1f), hsv[2]) else Color.hsv(hsv[0], hsv[1] * 0.6f, 1f)
    while (if (dark) glow.luminance() > 0.075f else glow.luminance() < 0.5f) {
        glow = lerp(glow, if (dark) Color.Black else Color.White, 0.06f)
    }
    return glow
}

/** The glow for the song playing, fading from one song's to the next; clear when there is none. */
@Composable
fun rememberSongGlow(thumbnailUrl: String?, on: Boolean, dark: Boolean): State<Color> {
    var cover by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(thumbnailUrl, on) { cover = if (on) coverAccentColor(thumbnailUrl) else null }
    val glow = cover?.let { songGlow(it, dark) } ?: (if (dark) Color.Black else Color.White).copy(alpha = 0f)
    return animateColorAsState(glow, tween(800), label = "songGlow")
}

/**
 * The page behind every screen in the Glass look: the song's colour coming in from two corners. [above] and [below]
 * are how far the window goes on past this, behind the phone's own bars, so the colour does not stop at their edge.
 */
fun DrawScope.drawSongGlow(glow: Color, above: Float, below: Float) {
    if (glow.alpha == 0f) return
    val area = Size(size.width, size.height + above + below)
    for ((x, y, strength) in listOf(Triple(0.1f, 0.12f, 0.95f), Triple(0.95f, 0.8f, 0.8f))) {
        val brush = Brush.radialGradient(
            0f to glow.copy(alpha = glow.alpha * strength),
            1f to glow.copy(alpha = 0f),
            center = Offset(area.width * x, area.height * y - above),
            radius = area.height * 0.62f,
        )
        drawRect(brush, Offset(0f, -above), area)
    }
}
