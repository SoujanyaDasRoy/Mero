package com.mero.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long things move, in milliseconds. Short enough to feel instant, long enough to be seen. */
object Motion {
    const val Press = 120
    const val Page = 320

    /** Quick away, slow to settle. The same curve as Mero on Windows. */
    val Glide = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    /** Sheets and the player: a spring without a bounce, so one turned round halfway carries on from where it is. */
    val Sheet = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow, IntOffset.VisibilityThreshold)
    val SheetIn = slideInVertically(Sheet) { it }
    /** Aimed past the edge, so it leaves the screen at speed instead of creeping over the last few millimetres. */
    val SheetOut = slideOutVertically(Sheet) { it * 5 / 4 }
}

/** Shows [content] for as long as there is a [value], sliding up and back down; on the way out it still shows the last one. */
@Composable
fun <T : Any> SlidingSheet(value: T?, content: @Composable (T) -> Unit) {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    AnimatedVisibility(value != null, enter = Motion.SheetIn, exit = Motion.SheetOut) {
        @Suppress("UNCHECKED_CAST")
        (last[0] as T?)?.let { content(it) }
    }
}

/**
 * Pull down to close: it follows the finger, and let go it either closes (far enough, or flicked) or springs back.
 * The way back to zero is the same spring as [Motion.SheetOut], so while closing the two add up to one movement
 * that starts where the finger left it.
 */
fun Modifier.pullDownToClose(enabled: Boolean, onClose: () -> Unit): Modifier = composed {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val far = with(density) { 96.dp.toPx() }
    val flick = with(density) { 600.dp.toPx() }
    draggable(
        rememberDraggableState { dy -> scope.launch { offset.snapTo((offset.value + dy).coerceAtLeast(0f)) } },
        Orientation.Vertical,
        enabled = enabled,
        onDragStopped = { speed ->
            if (speed > flick || (offset.value > far && speed > -flick)) onClose()
            offset.animateTo(0f, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow, 1f))
        },
    ).graphicsLayer { translationY = offset.value }
}

/** One button's icon turning into the next (play, pause, loading). */
@Composable
fun <T> Morph(state: T, content: @Composable (T) -> Unit) = AnimatedContent(
    state,
    transitionSpec = {
        (scaleIn(spring(0.6f, Spring.StiffnessMedium), 0.5f) + fadeIn(tween(Motion.Press)))
            .togetherWith(scaleOut(tween(Motion.Press), 0.5f) + fadeOut(tween(Motion.Press)))
    },
    contentAlignment = androidx.compose.ui.Alignment.Center,
    label = "morph",
) { content(it) }

/**
 * A tap target that dips to 97% under the finger and springs back, so everything pressable answers
 * the touch before the action happens. Same parameters as `clickable`.
 */
fun Modifier.clickableScaled(
    enabled: Boolean = true,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed && enabled) 0.97f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press",
    )
    graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(
            interactionSource = source,
            indication = LocalIndication.current,
            enabled = enabled,
            role = role,
            onClick = onClick,
        )
}

private val revealed = HashSet<String>()

/**
 * Lifts a section in (fades up a little, one after another) the first time it appears in this run of
 * the app, and never again: scrolling back to it, or returning to the screen, shows it as it is.
 */
fun Modifier.reveal(key: String, index: Int = 0): Modifier = composed {
    val first = remember(key) { revealed.add(key) }
    val progress = remember(key) { Animatable(if (first) 0f else 1f) }
    LaunchedEffect(key) {
        if (first) {
            delay(index * 45L)
            progress.animateTo(1f, tween(380, easing = Motion.Glide))
        }
    }
    graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 20.dp.toPx()
    }
}
