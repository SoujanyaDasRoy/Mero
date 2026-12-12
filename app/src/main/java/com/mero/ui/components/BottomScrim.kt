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
 * never runs under a bare capsule. Nothing else sits behind them: this is the only thing there.
 * (Taken from the Bhagavatam app.)
 */
@Composable
fun BottomScrim(modifier: Modifier = Modifier, height: Dp = 140.dp) {
    val glass = com.mero.ui.theme.LocalMeroExtras.current.glass
    val page = if (glass) com.mero.ui.theme.LocalMeroExtras.current.solid else MaterialTheme.colorScheme.background
    // Over the glass it stays just see-through enough for the colour, never enough to read text behind the bars.
    val colors = if (glass) listOf(page.copy(alpha = 0f), page.copy(alpha = 0.86f), page.copy(alpha = 0.93f))
    else listOf(page.copy(alpha = 0f), page.copy(alpha = 0.92f), page)
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(Brush.verticalGradient(colors)),
    )
}
