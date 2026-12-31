package com.mero.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import kotlin.math.abs
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.geometry.Offset
import com.mero.ui.components.fadingMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SyncAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.ui.components.LocalGlass
import com.mero.ui.components.glass
import com.mero.domain.LyricLine
import com.mero.domain.Origin
import com.mero.domain.Song
import com.mero.domain.asClock
import com.mero.ui.components.Artwork
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** Docked 64dp bar. Tapping anywhere but the buttons expands to Now Playing. */
@Composable
fun MiniPlayer(
    song: Song,
    /** The full player that grows out of it. */
    sheet: PlayerSheet,
    playing: Boolean,
    buffering: Boolean = false,
    // Read late: it ticks at 2Hz, and as a plain Float it recomposed every
    // caller above the mini-player along with it.
    progress: () -> Float,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onQueue: () -> Unit,
    /** The full player is over it: its text stops sliding, since nobody can see it. */
    covered: Boolean = false,
    /** Music shared with a friend: they show on the cover, and in place of the artist. */
    together: com.mero.data.friends.Together? = null,
    /** The screen under the bar, which its glass bends. */
    behind: com.mero.ui.components.Backdrop? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier
            .sheetBar(sheet)
            .fillMaxWidth()
            .height(64.dp)
            .glass(listOfNotNull(behind), if (LocalGlass.current) 20.dp else 16.dp, scheme.surfaceContainerHigh.copy(alpha = 0.5f))
            // Pull up and the full player grows out of it, sideways changes track. A bar this size
            // is mostly thumb-sized targets with gaps between them; the whole
            // strip responding to a flick is a bigger target than any of them.
            .pointerInput(sheet) {
                var moved = Offset.Zero
                var upward: Boolean? = null
                val speed = VelocityTracker()
                detectDragGestures(
                    onDragStart = { moved = Offset.Zero; upward = null; speed.resetTracking() },
                    onDragEnd = {
                        when {
                            upward == true -> sheet.release(speed.calculateVelocity().y)
                            moved.x < -SWIPE_THRESHOLD_PX -> onNext()
                            moved.x > SWIPE_THRESHOLD_PX -> onPrevious()
                        }
                    },
                    onDragCancel = { if (upward == true) sheet.release(0f) },
                ) { change, by ->
                    change.consume()
                    // A quick flick is only three or four samples, too few to tell its speed without the one before it counted as a drag.
                    if (upward == null) speed.addPosition(change.previousUptimeMillis, by - change.positionChangeIgnoreConsumed())
                    moved += by
                    val up = upward ?: (abs(moved.y) > abs(moved.x)).also { upward = it }
                    if (up) {
                        // From the distances and not the positions: the bar itself is moving.
                        speed.addPosition(change.uptimeMillis, moved)
                        sheet.pull(by.y)
                    }
                }
            }
            .clickable(onClick = onExpand),
    ) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(start = BAR_COVER_INSET, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                Artwork(song.thumbnailUrl, BAR_COVER.value.toInt(), radius = BAR_COVER_RADIUS.value.toInt())
                if (together != null) {
                    com.mero.ui.friends.Avatar(together.person.name, together.person.id, 20, Modifier.align(Alignment.BottomEnd))
                }
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(
                    song.title,
                    Modifier.fadingMarquee(iterations = if (covered) 0 else Int.MAX_VALUE),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Text(
                    together?.line ?: song.artist,
                    Modifier.fadingMarquee(iterations = if (covered) 0 else Int.MAX_VALUE),
                    fontSize = 12.sp,
                    color = if (together != null) scheme.primary else scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            IconButton(onClick = onPrevious) {
                Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(24.dp))
            }
            IconButton(onClick = onPlayPause) {
                com.mero.ui.components.Morph(if (buffering) null else playing) { on ->
                    if (on == null) {
                        CircularProgressIndicator(
                            Modifier.size(20.dp),
                            color = scheme.primary,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            if (on) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (on) "Pause" else "Play",
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(26.dp))
            }
            IconButton(onClick = onQueue) {
                Icon(Icons.Rounded.QueueMusic, "Queue", Modifier.size(22.dp))
            }
        }
        LinearProgressIndicator(
            progress = progress,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = if (LocalGlass.current) 20.dp else 12.dp)
                .fillMaxWidth()
                .height(2.dp),
            color = scheme.primary,
            trackColor = scheme.outlineVariant,
        )
    }
}

@Composable
fun QueueSheet(
    current: Song,
    position: PositionSec,
    queue: List<Song>,
    onClose: () -> Unit,
    onClear: () -> Unit,
    onPlay: (Song) -> Unit,
    onRemove: (Song) -> Unit,
    onReorder: (List<Song>) -> Unit,
    /** While friends listen: the pill, and what a song someone added says, with their face; null for one's own. */
    top: @Composable () -> Unit = {},
    addedBy: (Song) -> com.mero.data.friends.Person? = { null },
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme

    // Local copy so dragging stays smooth; the new order is persisted on drop
    // rather than on every swap.
    var items by remember(queue) { mutableStateOf(queue) }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        // Matched on key rather than index: the footer row is not reorderable.
        val fromIndex = items.indexOfFirst { it.id == from.key }
        val toIndex = items.indexOfFirst { it.id == to.key }
        if (fromIndex != -1 && toIndex != -1) {
            items = items.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        }
    }
    Column(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close") }
            Text("Queue", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Medium)
            IconButton(onClick = {}) {
                Icon(Icons.Rounded.PlaylistAdd, "Save queue", tint = scheme.onSurfaceVariant)
            }
            OutlinedButton(
                onClick = onClear,
                Modifier.padding(end = 8.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                Text("Clear", fontSize = 13.sp)
            }
        }

        top()
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            Text(
                "NOW PLAYING",
                Modifier.padding(bottom = 8.dp),
                fontSize = 11.sp,
                letterSpacing = 0.5.sp,
                color = scheme.onSurfaceVariant,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(scheme.surfaceContainerHigh)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Rounded.GraphicEq, null, Modifier.size(20.dp), tint = scheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(
                        current.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = scheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        current.artist,
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Text(position().asClock(), fontSize = 12.sp, color = scheme.onSurfaceVariant)
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        ) {
            Text(
                "NEXT UP · ${items.size}",
                Modifier.weight(1f),
                fontSize = 11.sp,
                letterSpacing = 0.5.sp,
                color = scheme.onSurfaceVariant,
            )
            Text("drag to reorder · swipe to remove", fontSize = 11.sp, color = scheme.onSurfaceVariant)
        }

        LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
            items(items, key = { it.id }) { song ->
                ReorderableItem(reorderState, key = song.id) { isDragging ->
                    val by = addedBy(song)
                    val before = items.getOrNull(items.indexOf(song) - 1)
                    // Who put them here: friends, the person, or Mero. A list all their own needs no heading.
                    fun from(s: Song) = when {
                        addedBy(s) != null -> "From friends"
                        s.origin == Origin.USER_CHOSE || s.origin == Origin.LISTEN_ALONG -> "From you"
                        else -> "Suggested"
                    }
                    val heading = from(song).takeIf { h -> if (before == null) h != "From you" || items.any { from(it) != h } else from(before) != h }
                    Column {
                    if (heading != null) Text(heading, Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurfaceVariant)
                    // Either way off the edge removes it: the row follows the
                    // finger, and past a third of the width it slides out.
                    val swipe = remember { Animatable(0f) }
                    val scope = rememberCoroutineScope()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .graphicsLayer {
                                translationX = swipe.value
                                alpha = 1f - (kotlin.math.abs(swipe.value) / size.width).coerceIn(0f, 0.7f)
                            }
                            .pointerInput(song.id) {
                                detectHorizontalDragGestures(
                                    onDragEnd = {
                                        scope.launch {
                                            if (kotlin.math.abs(swipe.value) > size.width / 3f) {
                                                swipe.animateTo(if (swipe.value > 0) size.width.toFloat() else -size.width.toFloat())
                                                onRemove(song)
                                            } else {
                                                swipe.animateTo(0f)
                                            }
                                        }
                                    },
                                    onDragCancel = { scope.launch { swipe.animateTo(0f) } },
                                ) { change, dx ->
                                    change.consume()
                                    scope.launch { swipe.snapTo(swipe.value + dx) }
                                }
                            }
                            .background(
                                if (isDragging) scheme.surfaceContainerHigh else Color.Transparent,
                            )
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IconButton(
                            onClick = {},
                            modifier = Modifier.draggableHandle(
                                onDragStopped = { onReorder(items) },
                            ),
                        ) {
                            Icon(
                                Icons.Rounded.DragIndicator,
                                contentDescription = "Reorder",
                                tint = if (isDragging) scheme.primary else scheme.outline,
                            )
                        }
                        Row(
                            Modifier
                                .weight(1f)
                                .clickable { onPlay(song) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Artwork(song.thumbnailUrl, 44)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    song.title,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    by?.let { "Added by " + it.name } ?: song.why?.let { song.artist.substringBefore(",") + " · " + it } ?: song.artist,
                                    fontSize = 12.sp,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (by != null) com.mero.ui.friends.Avatar(by.name, by.id, 24)
                        }
                        IconButton(onClick = { onRemove(song) }) {
                            Icon(
                                Icons.Rounded.Close,
                                "Remove",
                                Modifier.size(20.dp),
                                tint = scheme.onSurfaceVariant,
                            )
                        }
                    }
                    }
                }
            }
            item {
                Text(
                    "With Endless play on, Mero adds songs as these run low.",
                    Modifier.padding(16.dp),
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * How far a flick has to travel before it counts.
 *
 * Generous, because this is a 64dp strip: a short drag is usually someone
 * missing a button rather than asking for the next track.
 */
/** The small player's cover, which the full player's grows out of: its size, how far in it sits, and its corners. */
internal val BAR_COVER = 48.dp
internal val BAR_COVER_INSET = 8.dp
internal val BAR_COVER_RADIUS = 8.dp

private const val SWIPE_THRESHOLD_PX = 90f
