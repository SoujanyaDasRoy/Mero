package com.mero.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

data class Tab(val label: String, val selectedIcon: ImageVector, val icon: ImageVector)

/**
 * The floating capsule (glass, in the Glass look) with the app's tabs. The highlight glides to the tab picked; while it moves,
 * or while a finger holds it or slides along the bar, the glass one lifts into a lens (Lens.kt) that magnifies and bends
 * what is under it.
 *
 * [on] is the tab showing, or -1 where none is: then the lens comes up under the finger instead of travelling to it.
 * [behind] is the screen under the bar.
 */
@Composable
fun GlassTabBar(
    tabs: List<Tab>,
    on: Int,
    behind: Backdrop,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Or buttons that open something: those have no capsule, only the lens while a finger is on them. */
    role: Role = Role.Tab,
) {
    val scheme = MaterialTheme.colorScheme
    val capsule = RoundedCornerShape(32.dp)
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val items = rememberBackdrop()

    var lastTab by remember { mutableIntStateOf(on.coerceAtLeast(0)) }
    LaunchedEffect(on) { if (on >= 0) lastTab = on }
    // Where the highlight is and, while a finger slides it, where that is: both counted in tabs.
    var at by remember { mutableFloatStateOf(lastTab.toFloat()) }
    var finger by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    // How far the highlight was from the finger that took hold of it. It closes in once; after that the two are one.
    // A spring that chased the finger would be started afresh by every move, and a spring's first frame goes nowhere.
    var slack by remember { mutableFloatStateOf(0f) }
    val last = tabs.size - 1f
    LaunchedEffect(dragging, lastTab) {
        // The springs, sizes and stretch here and below are Square's (DampedDragAnimation.kt, LiquidBottomTabs.kt).
        val glide = spring(dampingRatio = 1f, stiffness = 1000f, visibilityThreshold = 0.001f)
        if (dragging) {
            animate(slack, 0f, animationSpec = glide) { left, _ -> slack = left; at = (finger + left).coerceIn(0f, last) }
        } else {
            animate(at, lastTab.toFloat(), animationSpec = glide) { now, _ -> at = now }
        }
    }
    // A finger resting on the tab showing lifts the lens before it moves.
    var held by remember { mutableStateOf(false) }
    val glass = LocalGlass.current
    val moving by remember { derivedStateOf { held || dragging || abs(at - lastTab) > 0.075f } }
    val up = glass && moving
    val lifted = animateFloatAsState(if (up) 1f else 0f, spring(dampingRatio = 1f, stiffness = 1000f), label = "navLens")
    val wide by animateFloatAsState(if (up) LENS_GROWTH else 1f, spring(dampingRatio = 0.6f, stiffness = 250f), label = "navLensWidth")
    val tall by animateFloatAsState(if (up) LENS_GROWTH else 1f, spring(dampingRatio = 0.7f, stiffness = 250f), label = "navLensHeight")
    val lensShown by remember { derivedStateOf { lifted.value > 0.01f } }
    // Quick movement draws it out like a drop.
    var speed by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(up) {
        var before = at
        var then = withFrameNanos { it }
        do {
            withFrameNanos { now ->
                val seconds = (now - then) / 1e9f
                if (seconds > 0f) speed += ((at - before) / seconds / last / 10f - speed) * (1f - exp(-14f * seconds))
                before = at
                then = now
            }
        } while (up || abs(speed) > 0.002f)
    }
    // The tab lit up: the one under the lens while it is held, otherwise the one showing.
    val under by remember { derivedStateOf { if (dragging) finger.roundToInt() else null } }
    val lit = under ?: if (on < 0) -1 else lastTab
    LaunchedEffect(under) {
        if (under != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    val light = scheme.background.luminance() > 0.5f
    // On glass the tab showing is a dip in the bar with a white icon; the colour comes from the page.
    val mark = if (glass) Color.Black.copy(alpha = if (light) 0.10f else 0.26f) else scheme.primaryContainer
    val chosen = if (glass && !light) Color.White else scheme.primary
    val pill by animateColorAsState(
        mark.copy(alpha = if (lit >= 0) mark.alpha else 0f),
        label = "navPillColour",
    )
    var row by remember { mutableStateOf(IntSize.Zero) }
    val gap = with(density) { 2.dp.toPx() }
    val tabWidth = (row.width - gap * (tabs.size - 1)) / tabs.size
    val inset = with(density) { 6.dp.toPx() }
    val pick by rememberUpdatedState(onPick)
    val none by rememberUpdatedState(on < 0)

    // Text stops growing at 1.3x so a label never wraps.
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
        Box(modifier.fillMaxWidth()) {
            // Buttons lie on the page as they are: a box round them would fight with the controls beside it.
            if (role == Role.Tab) {
                Box(
                    Modifier
                        .matchParentSize()
                        .then(
                            if (light) {
                                Modifier.shadow(18.dp, capsule, ambientColor = Color(0x331C1A17), spotColor = Color(0x331C1A17))
                            } else {
                                Modifier
                            },
                        )
                        .glass(listOf(behind), 32.dp, scheme.surfaceContainer.copy(alpha = if (light) 0.4f else 0.2f), edge = scheme.outlineVariant),
                )
            }
            Box(Modifier.fillMaxWidth().padding(6.dp)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .height(IntrinsicSize.Min)
                        .onSizeChanged { row = it }
                        .drawBehind {
                            if (lifted.value >= 1f) return@drawBehind
                            val width = (size.width - gap * (tabs.size - 1)) / tabs.size
                            drawRoundRect(
                                pill,
                                Offset(at * (width + gap), 0f),
                                Size(width, size.height),
                                CornerRadius(26.dp.toPx()),
                                alpha = 1f - lifted.value,
                            )
                        }
                        .pointerInput(tabs.size) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                val tab = (down.position.x * tabs.size / size.width).toInt().coerceIn(0, tabs.size - 1)
                                if (none) { lastTab = tab; at = tab.toFloat() }
                                held = tab == lastTab
                                try { waitForUpOrCancellation(PointerEventPass.Initial) } finally { held = false }
                            }
                        }
                        .pointerInput(tabs.size) {
                            fun tabAt(x: Float): Float {
                                val step = (size.width + gap) / tabs.size
                                return ((x - step / 2) / step).coerceIn(0f, tabs.size - 1f)
                            }
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    finger = tabAt(it.x)
                                    slack = at - finger
                                    dragging = true
                                },
                                onDragEnd = {
                                    lastTab = finger.roundToInt()
                                    dragging = false
                                    pick(lastTab)
                                },
                                onDragCancel = { dragging = false },
                            ) { change, _ ->
                                change.consume()
                                finger = tabAt(change.position.x)
                                at = (finger + slack).coerceIn(0f, last)
                            }
                        }
                        .backdropSource(items),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    tabs.forEachIndexed { index, tab ->
                        val selected = index == lit
                        val tint by animateColorAsState(
                            if (selected) chosen else scheme.onSurfaceVariant,
                            tween(200),
                            label = "navTint",
                        )
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                // Only the ripple needs the round ends; on a narrow bar they cut into the words.
                                .then(if (glass) Modifier else Modifier.clip(RoundedCornerShape(26.dp)))
                                // The lens is the answer to a touch; a ripple would show through it.
                                .selectable(index == on, interactionSource = null, indication = if (glass) null else LocalIndication.current, role = role) {
                                    // Re-tapping the current tab shouldn't rebuild it.
                                    if (index == on) return@selectable
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    lastTab = index
                                    pick(index)
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                if (selected) tab.selectedIcon else tab.icon,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(23.dp),
                            )
                            Text(
                                tab.label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = tint,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (lensShown && row.width > 0) {
                val round = RoundedCornerShape(50)
                // Held in a box that takes the bar's size, so a lens bigger than the bar never pushes it about.
                Box(Modifier.matchParentSize()) {
                    Box(
                        Modifier
                            // Read here and not above: a move then places the lens again and leaves the rest of the bar alone.
                            .layout { lens, _ ->
                                val width = tabWidth * wide / (1f - (abs(speed) * 0.75f).coerceAtMost(0.2f))
                                val height = row.height * tall * (1f - (abs(speed) * 0.25f).coerceAtMost(0.2f))
                                val placed = lens.measure(Constraints.fixed(width.roundToInt(), height.roundToInt()))
                                layout(0, 0) {
                                    placed.place(
                                        (inset + at * (tabWidth + gap) - (width - tabWidth) / 2).roundToInt(),
                                        (inset - (height - row.height) / 2).roundToInt(),
                                    )
                                }
                            }
                            .graphicsLayer { alpha = (lifted.value / 0.15f).coerceIn(0f, 1f) }
                            .shadow(10.dp, round, clip = false, ambientColor = Color(0x40000000), spotColor = Color(0x40000000))
                            .lens(behind, items, round, chosen) { lifted.value.coerceIn(0f, 1f) },
                    )
                }
            }
        }
    }
}

/** How much bigger than its tab the lens is when lifted. */
private const val LENS_GROWTH = 78f / 56f
