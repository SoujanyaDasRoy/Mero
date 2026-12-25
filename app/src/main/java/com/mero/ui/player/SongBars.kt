package com.mero.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.mero.playback.EqBands
import com.mero.playback.SpectrumAnalyser
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** Where the player's bars read the sound from; none in a preview, where they lie flat. */
val LocalSpectrum = staticCompositionLocalOf<SpectrumAnalyser?> { null }

/** As many heights as are ever drawn: 3dp bars 3dp apart, on a screen up to 1500dp wide. */
private const val MAX_BARS = 256

/** The heights of the bars, 0 to 1, following the sound. */
private class BarHeights {
    val heights = FloatArray(MAX_BARS)
    private val loudest = FloatArray(EqBands.count)

    /** One frame on towards [levels], or towards flat without any. True once there is nothing left to move. */
    fun step(levels: FloatArray?): Boolean {
        // Against the loudest that pitch has been lately, so a quiet song and the treble move as much as a loud bass.
        levels?.forEachIndexed { i, level -> loudest[i] = max(max(0.3f, level), loudest[i] * 0.998f) }
        var still = true
        for (i in heights.indices) {
            val to = if (levels == null) 0f else {
                // Neighbours far apart in pitch, and not all as tall: a waveform, not a hill.
                val pitch = (i * 13 % 32) / 31f * (levels.size - 1)
                val band = pitch.toInt().coerceAtMost(levels.size - 2)
                fun heard(b: Int) = (levels[b] / loudest[b]).pow(2.2f)
                (heard(band) + (heard(band + 1) - heard(band)) * (pitch - band)) * (0.55f + 0.45f * abs(sin(i * 2.4f)))
            }
            heights[i] += (to - heights[i]) * if (to > heights[i]) 0.75f else 0.3f
            if (abs(to - heights[i]) > 0.01f) still = false
        }
        return still
    }
}

/**
 * The song as a row of bars that rise and fall with what is heard, each with its own pitch. The first [done] of them
 * wear [played]. Read and animated while drawing only, so moving bars recompose nothing.
 */
@Composable
internal fun SongBars(done: () -> Float, playing: Boolean, played: Color, rest: Color, thumb: Color, modifier: Modifier) {
    val spectrum = LocalSpectrum.current
    val bars = remember { BarHeights() }
    val frame = remember { mutableIntStateOf(0) }
    val doneNow by rememberUpdatedState(done)
    // Only while it can be seen: with the screen off nothing is worked out.
    LifecycleStartEffect(spectrum) {
        spectrum?.drawing = true
        onStopOrDispose { spectrum?.drawing = false }
    }
    LaunchedEffect(playing, spectrum) {
        // The phone's "remove animations": the bars lie still.
        val moves = playing && coroutineContext[MotionDurationScale]?.scaleFactor != 0f
        var drawn = 0L
        while (true) {
            // 30 a second: it looks the same as the screen's 120, and the battery notices.
            val now = withFrameNanos { it }
            if (now - drawn < 30_000_000) continue
            drawn = now
            val still = bars.step(if (moves) spectrum?.heardNow() else null)
            frame.intValue++
            if (still && !moves) break
        }
    }
    Canvas(modifier) {
        frame.intValue
        val width = 3.dp.toPx()
        val at = doneNow() * size.width
        for (i in 0 until ((size.width + width) / (2 * width)).toInt().coerceAtMost(MAX_BARS)) {
            val x = i * 2 * width
            val tall = width + bars.heights[i] * (size.height - width)
            drawRoundRect(if (x + width / 2 < at) played else rest, Offset(x, (size.height - tall) / 2), Size(width, tall), CornerRadius(width / 2))
        }
        val pill = 4.dp.toPx()
        drawRoundRect(thumb, Offset((at - pill / 2).coerceIn(0f, size.width - pill), 0f), Size(pill, size.height), CornerRadius(pill / 2))
    }
}
