package com.mero.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Glass look puts words straight on the playing song's colour, so no cover may make them unreadable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SongGlowTest {
    private val covers = listOf(
        Color.White, Color.Black, Color.Yellow, Color.Red, Color.Green, Color.Blue, Color.Cyan, Color.Magenta,
        Color(0xFF7F7F7F), Color(0xFFFFE8D0), Color(0xFF101830),
    )

    private fun contrast(a: Color, b: Color): Float {
        val (dim, bright) = listOf(a.luminance(), b.luminance()).sorted()
        return (bright + 0.05f) / (dim + 0.05f)
    }

    @Test
    fun `small grey words stay readable on every cover's colour`() {
        // onSurfaceVariant in Theme.kt, the faintest words there are.
        for (cover in covers) {
            assertTrue("dark, $cover", contrast(songGlow(cover, dark = true), Color(0xFFCAC4D0)) >= 4.5f)
            assertTrue("light, $cover", contrast(songGlow(cover, dark = false), Color(0xFF53433E)) >= 4.5f)
        }
    }

    @Test
    fun `a dark cover does not make the light page muddy`() {
        val hsv = FloatArray(3)
        for (cover in listOf(Color(0xFF7A3018), Color(0xFF401020), Color(0xFF102848))) {
            android.graphics.Color.colorToHSV(songGlow(cover, dark = false).toArgb(), hsv)
            assertTrue("$cover came out at ${hsv[2]}", hsv[2] > 0.95f)
        }
    }

    @Test
    fun `the colour is still the cover's`() {
        val hsv = FloatArray(3)
        for (dark in listOf(true, false)) {
            android.graphics.Color.colorToHSV(songGlow(Color.Blue, dark).toArgb(), hsv)
            // Compose mixes by how colours look, so the hue's number drifts a little on the way to white.
            assertTrue("blue stays blue, not ${hsv[0]}", hsv[0] in 210f..255f && hsv[1] > 0.2f)
        }
    }
}
