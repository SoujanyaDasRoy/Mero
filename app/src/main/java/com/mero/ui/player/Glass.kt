package com.mero.ui.player

import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mero.data.atArtworkSize
import com.mero.ui.theme.LocalMeroExtras

/** True inside a player drawn over [PlayerBackdrop]: its own ground is then see-through. */
val LocalGlass = staticCompositionLocalOf { false }

/** What a player or a full-screen sheet paints as its ground: the surface, or nothing over the glass. */
@Composable
fun playerGround(): Color = if (LocalGlass.current) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer

/** The cover fetched tiny and stretched (a blur by itself), blurred further on Android 12+, with richer colour. */
@Composable
private fun SoftArt(url: String?, saturation: Float) {
    Crossfade(url, animationSpec = tween(700), label = "glass") { art ->
        if (art != null) {
            AsyncImage(
                model = art.atArtworkSize(60),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = remember(saturation) { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(saturation) }) },
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(48.dp) else Modifier),
            )
        }
    }
}

/**
 * The glass behind the whole app: the current cover, very soft, under a veil of the page colour so text
 * stays readable. With nothing playing it is a quiet wash of the accent.
 */
@Composable
fun AmbientBackdrop(url: String?, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val solid = LocalMeroExtras.current.solid
    val light = solid.luminance() > 0.5f
    Box(modifier.fillMaxSize().background(solid)) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.linearGradient(listOf(scheme.primary.copy(alpha = 0.22f), Color.Transparent, scheme.tertiary.copy(alpha = 0.16f))),
            ),
        )
        SoftArt(url, saturation = 1.5f)
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to solid.copy(alpha = if (light) 0.55f else 0.45f),
                    0.5f to solid.copy(alpha = if (light) 0.72f else 0.62f),
                    0.9f to solid.copy(alpha = if (light) 0.85f else 0.82f),
                    // Meets the fade above the system navigation bar, so no edge shows there.
                    1f to solid.copy(alpha = 0.93f),
                ),
            ),
        )
    }
}

/**
 * Behind Now Playing and its sheets: the poster's own colours, kept strong. The blurred cover, its main
 * colour washed over it, and only a light dark veil so white text reads. Always dark, in either theme.
 */
@Composable
fun PlayerBackdrop(url: String?, modifier: Modifier = Modifier) {
    var cover by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(url) { cover = coverVividColor(url) }
    Box(modifier.fillMaxSize().background(Color(0xFF121114))) {
        SoftArt(url, saturation = 1.8f)
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to (cover ?: Color.Transparent).copy(alpha = if (cover == null) 0f else 0.28f),
                    1f to (cover ?: Color.Transparent).copy(alpha = if (cover == null) 0f else 0.45f),
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.18f),
                    0.55f to Color.Black.copy(alpha = 0.32f),
                    1f to Color.Black.copy(alpha = 0.55f),
                ),
            ),
        )
    }
}
