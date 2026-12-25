package com.mero.ui.friends

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.mero.data.friends.Friend
import com.mero.data.friends.FriendStarts
import com.mero.data.friends.FriendsOverview
import com.mero.data.friends.Person
import com.mero.ui.components.Artwork

private sealed interface Card

/** One thing a friend is asking of this listener right now. */
private data class Ask(val key: String, val person: Person, val title: String, val body: String, val yes: String, val no: String) : Card

/** A friend who has just started playing. */
private data class Started(val friend: Friend) : Card

/** How long a friend's new song stays in sight before the card leaves by itself. */
private const val STARTED_MS = 8_000L

/**
 * A floating card at the top of the screen for what friends ask right now (to listen along, to be friends) and, in
 * passing, for a friend who has just started playing. It floats above whatever screen is open, so nobody has to be on
 * Friends to see it. "Not now" or "Decline" answers; a passing card can be flicked away.
 */
@Composable
fun FriendPopup(
    overview: FriendsOverview?,
    onListen: (Friend) -> Unit,
    onOpenFriends: () -> Unit,
    onAllowListen: (Long) -> Unit,
    onDeclineListen: (Long) -> Unit,
    onAcceptFriend: (Long) -> Unit,
    onDeclineFriend: (Long) -> Unit,
) {
    var hidden by remember { mutableStateOf(emptySet<String>()) }
    val starts = remember { FriendStarts() }
    var started by remember { mutableStateOf<Started?>(null) }
    LaunchedEffect(overview) { overview?.let { o -> starts.look(o).firstOrNull()?.let { started = Started(it) } } }
    LaunchedEffect(started) {
        if (started != null) {
            kotlinx.coroutines.delay(STARTED_MS)
            started = null
        }
    }
    val asks = buildList {
        overview?.listenAsks?.forEach { add(Ask("l${it.id}", it, "${it.name} wants to listen along", "They'll hear what you play, from right where you are.", "Let them", "Not now")) }
        overview?.incoming?.forEach { add(Ask("f${it.id}", it, "${it.name} wants to be friends", it.username?.let { u -> "@$u on Mero" } ?: "On Mero", "Accept", "Decline")) }
    }.filter { it.key !in hidden }
    val card: Card? = asks.firstOrNull() ?: started

    // The last card stays drawn while it leaves.
    val last = remember { arrayOfNulls<Card>(1) }
    if (card != null) last[0] = card
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = card != null
    if (visible.isIdle && !visible.currentState) return

    Popup(alignment = Alignment.TopCenter, properties = PopupProperties(focusable = false)) {
        AnimatedVisibility(
            visible,
            enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = 380f)) { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
        ) {
            Surface(
                modifier = Modifier.statusBarsPadding().padding(12.dp).fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
                shadowElevation = 12.dp,
            ) {
                when (val c = last[0]) {
                    is Ask -> AskCard(
                        c,
                        onYes = { hidden = hidden + c.key; if (c.key.startsWith("l")) onAllowListen(c.person.id) else onAcceptFriend(c.person.id) },
                        onNo = { hidden = hidden + c.key; if (c.key.startsWith("l")) onDeclineListen(c.person.id) else onDeclineFriend(c.person.id) },
                        onLater = if (asks.size > 1) ({ hidden = hidden + c.key }) else null,
                    )
                    is Started -> StartedCard(
                        c.friend,
                        onListen = { started = null; onListen(c.friend) },
                        onOpen = { started = null; onOpenFriends() },
                        onAway = { started = null },
                    )
                    null -> Unit
                }
            }
        }
    }
}

/** One line of news and one thing to do: the cover, who, the song, and Listen. */
@Composable
private fun StartedCard(friend: Friend, onListen: () -> Unit, onOpen: () -> Unit, onAway: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val p = friend.presence ?: return
    Row(
        Modifier
            .pointerInput(friend.id) { detectVerticalDragGestures { _, dy -> if (dy < -4f) onAway() } }
            .clickable(onClickLabel = "Open Friends", onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(p.thumb, 52, radius = 14)
        Column(Modifier.weight(1f)) {
            Text("${friend.name} is playing", fontSize = 12.sp, color = scheme.primary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(p.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(p.artist, fontSize = 12.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Button(onClick = onListen, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) {
            Icon(Icons.Rounded.Headphones, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Listen")
        }
    }
}

@Composable
private fun AskCard(ask: Ask, onYes: () -> Unit, onNo: () -> Unit, onLater: (() -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(scheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(ask.person.name.trim().take(1).uppercase(), color = scheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(ask.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(ask.body, fontSize = 13.sp, color = scheme.onSurfaceVariant)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onYes) { Text(ask.yes) }
                TextButton(onClick = onNo) { Text(ask.no) }
                if (onLater != null) TextButton(onClick = onLater) { Text("Later") }
            }
        }
    }
}
