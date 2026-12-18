package com.mero.ui.friends

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.mero.data.friends.FriendsOverview
import com.mero.data.friends.Person

/** One thing a friend is asking of this listener right now. */
private data class Ask(val key: String, val person: Person, val title: String, val body: String, val yes: String, val no: String)

/**
 * A floating card at the top of the screen for what friends ask right now: to listen along, to be friends. It floats
 * above whatever screen is open, so nobody has to be on Friends to see it. "Not now" or "Decline" answers; the cross only
 * hides it until the app is opened again.
 */
@Composable
fun FriendPopup(
    overview: FriendsOverview?,
    onAllowListen: (Long) -> Unit,
    onDeclineListen: (Long) -> Unit,
    onAcceptFriend: (Long) -> Unit,
    onDeclineFriend: (Long) -> Unit,
) {
    var hidden by remember { mutableStateOf(emptySet<String>()) }
    val asks = buildList {
        overview?.listenAsks?.forEach { add(Ask("l${it.id}", it, "${it.name} wants to listen along", "They'll hear what you play, from right where you are.", "Let them", "Not now")) }
        overview?.incoming?.forEach { add(Ask("f${it.id}", it, "${it.name} wants to be friends", it.username?.let { u -> "@$u on Mero" } ?: "On Mero", "Accept", "Decline")) }
    }.filter { it.key !in hidden }
    val ask = asks.firstOrNull()
    if (ask == null) return
    val scheme = MaterialTheme.colorScheme
    Popup(alignment = Alignment.TopCenter, properties = PopupProperties(focusable = false)) {
        AnimatedVisibility(
            visible = true,
            enter = slideInVertically(spring(dampingRatio = 0.8f)) { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
        ) {
            Surface(
                modifier = Modifier.statusBarsPadding().padding(12.dp).fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = scheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
                shadowElevation = 12.dp,
            ) {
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
                            Button(onClick = {
                                hidden = hidden + ask.key
                                if (ask.key.startsWith("l")) onAllowListen(ask.person.id) else onAcceptFriend(ask.person.id)
                            }) { Text(ask.yes) }
                            TextButton(onClick = {
                                hidden = hidden + ask.key
                                if (ask.key.startsWith("l")) onDeclineListen(ask.person.id) else onDeclineFriend(ask.person.id)
                            }) { Text(ask.no) }
                            if (asks.size > 1) TextButton(onClick = { hidden = hidden + ask.key }) { Text("Later") }
                        }
                    }
                }
            }
        }
    }
}
