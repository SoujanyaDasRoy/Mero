package com.mero.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

data class Tab(val label: String, val selectedIcon: ImageVector, val icon: ImageVector)

/**
 * The floating capsule (glass, in the Glass look) with the app's tabs. The highlight glides to the tab picked; while it moves,
 * or while a finger holds it or slides along the bar, the glass one lifts into a lens (Lens.kt) that magnifies and bends
 * what is under it.
 *
 * [on] is the tab showing, or -1 on a page that is no tab. [behind] is the screen under the bar.
 */
@Composable
fun GlassTabBar(tabs: List<Tab>, on: Int, behind: Backdrop, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val capsule = RoundedCornerShape(32.dp)
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val items = rememberBackdrop()

    var lastTab by remember { mutableIntStateOf(0) }
    if (on >= 0) lastTab = on
    // Where the finger is, in tabs, while it slides along the bar.
    var dragged by remember { mutableStateOf<Float?>(null) }
    val target = dragged ?: lastTab.toFloat()
    // The springs, sizes and stretch from here to `tall` are Square's (DampedDragAnimation.kt, LiquidBottomTabs.kt).
    val glide = remember { Animatable(lastTab.toFloat()) }
    LaunchedEffect(target) { glide.animateTo(target, spring(dampingRatio = 1f, stiffness = 1000f)) }
    val at = glide.value
    // A finger resting on the tab showing lifts the lens before it moves.
    var held by remember { mutableStateOf(false) }
    val glass = LocalGlass.current
    val up = glass && (held || dragged != null || abs(at - target) > 0.075f)
    val lifted by animateFloatAsState(if (up) 1f else 0f, spring(dampingRatio = 1f, stiffness = 1000f), label = "navLens")
    val wide by animateFloatAsState(if (up) LENS_GROWTH else 1f, spring(dampingRatio = 0.6f, stiffness = 250f), label = "navLensWidth")
    val tall by animateFloatAsState(if (up) LENS_GROWTH else 1f, spring(dampingRatio = 0.7f, stiffness = 250f), label = "navLensHeight")
    // Quick movement draws it out like a drop.
    val speed by animateFloatAsState(glide.velocity / (tabs.size - 1) / 10f, spring(dampingRatio = 0.5f, stiffness = 300f), label = "navLensSpeed")
    // The tab lit up: the one under the lens while it is held, otherwise the one showing.
    val lit = dragged?.roundToInt() ?: on
    LaunchedEffect(dragged?.roundToInt()) {
        if (dragged != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
    val grabbed = remember { mutableFloatStateOf(0f) }

    // Text stops growing at 1.3x so a label never wraps.
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
        Box(modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).fillMaxWidth()) {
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
            Box(Modifier.fillMaxWidth().padding(6.dp)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .height(IntrinsicSize.Min)
                        .onSizeChanged { row = it }
                        .drawBehind {
                            val width = (size.width - gap * (tabs.size - 1)) / tabs.size
                            drawRoundRect(
                                pill,
                                Offset(at * (width + gap), 0f),
                                Size(width, size.height),
                                CornerRadius(26.dp.toPx()),
                                alpha = 1f - lifted,
                            )
                        }
                        .pointerInput(tabs.size) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                held = (down.position.x * tabs.size / size.width).toInt() == lastTab
                                try { waitForUpOrCancellation(PointerEventPass.Initial) } finally { held = false }
                            }
                        }
                        .pointerInput(tabs.size) {
                            fun tabAt(x: Float): Float {
                                val step = (size.width + gap) / tabs.size
                                return ((x - step / 2) / step).coerceIn(0f, tabs.size - 1f)
                            }
                            detectHorizontalDragGestures(
                                onDragStart = { grabbed.floatValue = it.x; dragged = tabAt(it.x) },
                                onDragEnd = {
                                    val to = tabAt(grabbed.floatValue).roundToInt()
                                    dragged = null
                                    lastTab = to
                                    pick(to)
                                },
                                onDragCancel = { dragged = null },
                            ) { change, _ ->
                                change.consume()
                                grabbed.floatValue = change.position.x
                                dragged = tabAt(change.position.x)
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
                                .clip(RoundedCornerShape(26.dp))
                                // The lens is the answer to a touch; a ripple would show through it.
                                .selectable(index == on, interactionSource = null, indication = if (glass) null else LocalIndication.current, role = Role.Tab) {
                                    // Re-tapping the current tab shouldn't rebuild it.
                                    if (index == on) return@selectable
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
                            )
                        }
                    }
                }
            }
            if (lifted > 0.01f && row.width > 0) {
                val width = tabWidth * wide / (1f - (speed * 0.75f).coerceIn(-0.2f, 0.2f))
                val height = row.height * tall * (1f - (speed * 0.25f).coerceIn(-0.2f, 0.2f))
                val left = inset + at * (tabWidth + gap) - (width - tabWidth) / 2
                val top = inset - (height - row.height) / 2
                val round = RoundedCornerShape(50)
                // Held in a box that takes the bar's size, so a lens bigger than the bar never pushes it about.
                Box(Modifier.matchParentSize()) {
                Box(
                    Modifier
                        .wrapContentSize(Alignment.TopStart, unbounded = true)
                        .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
                        .size(with(density) { width.toDp() }, with(density) { height.toDp() })
                        .graphicsLayer { alpha = (lifted / 0.15f).coerceIn(0f, 1f) }
                        .shadow(10.dp, round, clip = false, ambientColor = Color(0x40000000), spotColor = Color(0x40000000))
                        .lens(behind, items, round, chosen, lifted.coerceIn(0f, 1f)),
                )
                }
            }
        }
    }
}

/** How much bigger than its tab the lens is when lifted. */
private const val LENS_GROWTH = 78f / 56f
