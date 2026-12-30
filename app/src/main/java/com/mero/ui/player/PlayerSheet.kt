package com.mero.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The full player growing out of the small one. One number, [progress], says how far open it is; a finger on either of
 * them moves it, and so does a spring once the finger is gone. The page, its corners and the cover are all drawn from it.
 */
class PlayerSheet(private val scope: CoroutineScope, density: Density) {
    /** Whether it is open, or on its way there. */
    var opened by mutableStateOf(false)

    private val open = Animatable(0f)
    val progress: Float get() = open.value.coerceIn(0f, 1f)

    /** Whether any of the full player can be seen. */
    val showing by derivedStateOf { opened || open.value > 0f }

    /** The small player, in the window. */
    internal var bar by mutableStateOf(Rect.Zero)
    internal var host by mutableStateOf(Rect.Zero)
    internal var page by mutableStateOf<LayoutCoordinates?>(null)

    /** How far a slow pull has to go. Opening asks for less: nobody pulls the small player up by accident. */
    private val far = with(density) { 64.dp.toPx() }
    private val near = with(density) { 20.dp.toPx() }
    private val flick = with(density) { 350.dp.toPx() }

    /** Where the small player's top edge is on the page: how far there is to go. */
    internal val travel: Float
        get() = (if (bar.isEmpty) host.height * 0.85f else bar.top - host.top).coerceAtLeast(1f)

    /** A finger moved by [dy], down being more. */
    fun pull(dy: Float) {
        scope.launch { open.snapTo((open.value - dy / travel).coerceIn(0f, 1f)) }
    }

    /** The finger let go, moving at [speed] pixels a second, down being more. */
    fun release(speed: Float) {
        scope.launch {
            val moved = (if (opened) 1f - progress else progress) * travel
            if (leavesRest(moved, if (opened) speed else -speed, if (opened) far else near, flick)) opened = !opened
            settle(-speed / travel)
        }
    }

    internal suspend fun settle(speed: Float = open.velocity) {
        // The default threshold, a hundredth, is a visible jump over a whole screen.
        open.animateTo(if (opened) 1f else 0f, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow, 0.0005f), speed)
    }
}

/** Whether a sheet let go of goes to its other end: [moved] so far from where it rested, at [speed] away from there. */
internal fun leavesRest(moved: Float, speed: Float, far: Float, flick: Float): Boolean =
    speed > flick || (moved > far && speed > -flick)

@Composable
fun rememberPlayerSheet(density: Density): PlayerSheet {
    val scope = rememberCoroutineScope()
    val sheet = remember { PlayerSheet(scope, density) }
    LaunchedEffect(sheet.opened) { sheet.settle() }
    return sheet
}

private val LocalPlayerSheet = staticCompositionLocalOf<PlayerSheet?> { null }

/** By this much of the way the full player has faded in over the small one. */
private const val FADED = 0.2f

/** The small player: it rides up with the edge of the page growing out of it, until the page has covered it. */
fun Modifier.sheetBar(sheet: PlayerSheet): Modifier = this
    .onGloballyPositioned { sheet.bar = Rect(it.positionInRoot(), it.size.toSize()) }
    .graphicsLayer {
        translationY = -sheet.travel * sheet.progress
        alpha = if (sheet.progress < FADED) 1f else 0f
    }

/** The full player's cover, [radius] round: it starts as the one in the small player and grows into its own place. */
fun Modifier.sheetCover(radius: Dp): Modifier = composed {
    val sheet = LocalPlayerSheet.current ?: return@composed this
    var cover by remember { mutableStateOf<LayoutCoordinates?>(null) }
    onGloballyPositioned { cover = it }.graphicsLayer {
        val p = sheet.progress
        val page = sheet.page?.takeIf { it.isAttached }
        val here = cover?.takeIf { it.isAttached }
        if (p == 1f || page == null || here == null) return@graphicsLayer
        val whole = page.localBoundingBoxOf(here, clipBounds = false)
        val small = BAR_COVER.toPx()
        val inset = BAR_COVER_INSET.toPx()
        val from = Offset(sheet.bar.left - sheet.host.left + inset + small / 2, inset + small / 2)
        val grown = lerp(small / whole.minDimension.coerceAtLeast(1f), 1f, p)
        val by = lerp(from, whole.center, p) - whole.center
        translationX = by.x
        translationY = by.y
        scaleX = grown
        scaleY = grown
        shape = RoundedCornerShape(lerp(BAR_COVER_RADIUS.toPx(), radius.toPx(), p) / grown)
        clip = true
    }
}

/** What lies where the cover passes on its way up: it comes in once the cover is clear of it. */
fun Modifier.sheetLate(): Modifier = composed {
    val sheet = LocalPlayerSheet.current ?: return@composed this
    graphicsLayer { alpha = ((sheet.progress - 0.7f) / 0.3f).coerceIn(0f, 1f) }
}

/** The full player over everything else, while any of it shows. [pullable] is whether a pull down closes it. */
@Composable
fun PlayerSheetHost(sheet: PlayerSheet, pullable: Boolean, color: Color, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().onGloballyPositioned { sheet.host = Rect(it.positionInRoot(), it.size.toSize()) }) {
        if (!sheet.showing) return@Box
        Surface(
            Modifier
                .fillMaxSize()
                // Outside the layer below, so what it measures does not move under the finger.
                .draggable(
                    rememberDraggableState { sheet.pull(it) },
                    Orientation.Vertical,
                    enabled = pullable,
                    onDragStopped = { sheet.release(it) },
                )
                .graphicsLayer {
                    val p = sheet.progress
                    translationY = sheet.travel * (1f - p)
                    alpha = (p / FADED).coerceAtMost(1f)
                    if (p < 1f) {
                        val bar = sheet.bar
                        val narrow = !bar.isEmpty
                        shape = Window(
                            left = if (narrow) lerp(bar.left - sheet.host.left, 0f, p) else 0f,
                            right = if (narrow) lerp(bar.right - sheet.host.left, size.width, p) else size.width,
                            height = lerp(if (narrow) bar.height else size.height * 0.1f, size.height, p),
                            radius = 20.dp.toPx() * (1f - p * p * p * p * p),
                        )
                        clip = true
                    }
                }
                .onGloballyPositioned { sheet.page = it },
            color = color,
        ) {
            CompositionLocalProvider(LocalPlayerSheet provides sheet, content = content)
        }
    }
}

/** The part of the page that shows: a rounded rectangle down from its top edge. */
private class Window(val left: Float, val right: Float, val height: Float, val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Rounded(RoundRect(left, 0f, right, height, CornerRadius(radius)))
}
