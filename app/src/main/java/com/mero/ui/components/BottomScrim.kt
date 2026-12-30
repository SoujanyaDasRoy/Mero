package com.mero.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Fades scrolling content into the page colour behind the floating tab bar and mini player, so text
 * does not fight with the bars. In the Glass look the bars draw the screen beneath them unfaded, and the
 * fade is light enough to leave the song's colours around them.
 * (Taken from the Bhagavatam app.)
 */
@Composable
fun BottomScrim(modifier: Modifier = Modifier, height: Dp = 140.dp) {
    val page = MaterialTheme.colorScheme.background
    val (middle, end) = if (LocalGlass.current) 0.12f to 0.35f else 0.92f to 1f
    val colors = listOf(page.copy(alpha = 0f), page.copy(alpha = middle), page.copy(alpha = end))
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(Brush.verticalGradient(colors)),
    )
}
