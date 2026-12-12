package com.mero.ui.player

import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mero.data.atArtworkSize

/** True inside a player drawn over [GlassBackdrop]: its own ground is then see-through. */
val LocalGlass = staticCompositionLocalOf { false }

/** What a player paints as its ground: the theme's surface, or nothing over the glass. */
@Composable
fun playerGround(): Color = if (LocalGlass.current) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer

/**
 * The cover art, very soft and darkened (or lightened in a light theme), filling the screen behind the
 * player. The picture is fetched tiny on purpose: stretched, it is already a blur on every Android version;
 * Android 12+ blurs it further. A scrim keeps text readable on any cover.
 */
@Composable
fun GlassBackdrop(url: String?, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val light = scheme.surface.luminance() > 0.5f
    Box(modifier.fillMaxSize().background(scheme.surfaceContainer)) {
        Crossfade(url, animationSpec = tween(700), label = "glass") { art ->
            if (art != null) {
                AsyncImage(
                    model = art.atArtworkSize(60),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(48.dp) else Modifier),
                )
            }
        }
        val veil = if (light) Color.White else Color.Black
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to veil.copy(alpha = if (light) 0.35f else 0.25f),
                    0.55f to veil.copy(alpha = if (light) 0.55f else 0.5f),
                    1f to veil.copy(alpha = if (light) 0.8f else 0.78f),
                ),
            ),
        )
    }
}
