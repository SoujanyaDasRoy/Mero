package com.mero.ui.friends

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.data.friends.Friend
import com.mero.data.friends.FriendLink
import com.mero.data.friends.FriendsOverview
import com.mero.data.friends.Person
import com.mero.ui.components.Artwork

/** What the Friends screen can ask for; MeroApp runs each against the site (FriendsController.act). */
data class FriendsActions(
    val onBack: () -> Unit,
    val onTurnOnMeroId: () -> Unit,
    val onAsk: (String) -> Unit,
    val onAccept: (Long) -> Unit,
    val onRemove: (Long) -> Unit,
    val onListenAlong: (Long) -> Unit,
    val onAllowListen: (Long) -> Unit,
    val onEndListen: (Long) -> Unit,
    val onPlaySong: (Friend) -> Unit,
    val onShareLink: (String) -> Unit,
    val onSetName: (String) -> Unit,
    val onSetShare: (Boolean) -> Unit,
)

/**
 * Friends: listen requests on top, who is playing what (live first), Listen along; then adding a friend, your friend
 * link (shared through the phone's share sheet), requests, and whether friends see what you play.
 */
@Composable
fun FriendsScreen(
    overview: FriendsOverview?,
    signedIn: Boolean,
    error: String?,
    actions: FriendsActions,
    contentPadding: PaddingValues,
) {
    val scheme = MaterialTheme.colorScheme
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Text("Friends", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (!signedIn) {
            item {
                Text(
                    "Friends use your Mero ID: it keeps your library in step across your devices and lets friends find you. No email, no Google account.",
                    color = scheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Button(onClick = actions.onTurnOnMeroId) { Text("Turn on Mero ID") }
                if (error != null) Text(error, Modifier.padding(top = 12.dp), color = scheme.error)
            }
            return@LazyColumn
        }
        if (overview == null) {
            item { Text("Looking for your friends…", color = scheme.onSurfaceVariant) }
            return@LazyColumn
        }
        items(overview.listenAsks, key = { "ask" + it.id }) { p ->
            Banner("${p.name} wants to listen along with you", "They'll hear what you play, at the same spot.") {
                TextButton(onClick = { actions.onEndListen(p.id) }) { Text("Not now") }
                Button(onClick = { actions.onAllowListen(p.id) }) { Text("Let them") }
            }
        }
        items(overview.listeners, key = { "listener" + it.id }) { p ->
            Banner("${p.name} is listening along with you", null) {
                TextButton(onClick = { actions.onEndListen(p.id) }) { Text("Stop") }
            }
        }
        overview.following?.let { f ->
            item(key = "following") {
                Banner(
                    if (f.accepted) "You're listening along with ${f.host.name}" else "Waiting for ${f.host.name} to let you listen",
                    if (f.accepted) "Play something yourself and you'll stop following." else null,
                ) { TextButton(onClick = { actions.onEndListen(f.host.id) }) { Text(if (f.accepted) "Stop" else "Cancel") } }
            }
        }
        if (error != null) item(key = "error") { Text(error, color = scheme.error) }

        val live = overview.friends.filter(overview::isLive)
        val rest = overview.friends - live.toSet()
        if (overview.friends.isEmpty()) {
            item(key = "none") {
                Text("No friends on Mero yet. Share your friend link below, or add someone by their username.", color = scheme.onSurfaceVariant)
            }
        }
        if (live.isNotEmpty()) item(key = "live-head") { SectionTitle("Listening now") }
        items(live, key = { "f" + it.id }) { Box(Modifier.animateItem()) { FriendRow(it, overview, true, actions) } }
        if (rest.isNotEmpty()) item(key = "rest-head") { SectionTitle(if (live.isEmpty()) "Your friends" else "Everyone else") }
        items(rest, key = { "f" + it.id }) { Box(Modifier.animateItem()) { FriendRow(it, overview, false, actions) } }

        item(key = "add") { AddFriend(overview, actions) }
        if (overview.incoming.isNotEmpty() || overview.outgoing.isNotEmpty()) {
            item(key = "req-head") { SectionTitle("Requests") }
            items(overview.incoming, key = { "in" + it.id }) { Box(Modifier.animateItem()) { RequestRow(it, true, actions) } }
            items(overview.outgoing, key = { "out" + it.id }) { Box(Modifier.animateItem()) { RequestRow(it, false, actions) } }
        }
        item(key = "you") { YouCard(overview, actions) }
    }
}

@Composable
private fun SectionTitle(text: String) =
    Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))

@Composable
private fun Banner(title: String, line: String?, buttons: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(scheme.secondaryContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = scheme.onSecondaryContainer)
        if (line != null) Text(line, fontSize = 13.sp, color = scheme.onSecondaryContainer.copy(alpha = 0.8f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { buttons() }
    }
}

/** A friend's initial in a soft circle: there are no profile pictures. */
@Composable
private fun Avatar(name: String, size: Int, live: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Box {
        Box(
            Modifier.size(size.dp).clip(CircleShape).background(scheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Text(name.take(1).uppercase(), fontWeight = FontWeight.Bold, fontSize = (size * 0.42).sp, color = scheme.onPrimaryContainer) }
        if (live) {
            Box(
                Modifier.align(Alignment.BottomEnd).size(14.dp).clip(CircleShape).background(scheme.surface).padding(3.dp)
                    .clip(CircleShape).background(Color(0xFF7FD8CA)),
            )
        }
    }
}

private fun ago(ms: Long) = when {
    ms < 60_000 -> "just now"
    ms < 3_600_000 -> "${ms / 60_000} min ago"
    ms < 86_400_000 -> "${ms / 3_600_000} h ago"
    else -> "${ms / 86_400_000} d ago"
}

@Composable
private fun FriendRow(f: Friend, o: FriendsOverview, live: Boolean, actions: FriendsActions) {
    val scheme = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(scheme.surfaceContainerHigh).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(f.name, 44, live)
        val p = f.presence
        Column(Modifier.weight(1f)) {
            Text(f.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    !f.sharing -> "Keeps what they play private"
                    p == null -> "Hasn't played anything yet"
                    live -> "▶ ${p.title} · ${p.artist}"
                    else -> "${p.title} · ${p.artist} · ${ago(o.now - p.at)}"
                },
                fontSize = 13.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (p != null && f.sharing) Artwork(p.thumb, 40, radius = 8)
        when {
            o.following?.host?.id == f.id -> FilledTonalButton(onClick = { actions.onEndListen(f.id) }) { Text(if (o.following.accepted) "Stop" else "Cancel") }
            live && f.sharing -> Button(onClick = { actions.onListenAlong(f.id) }, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Listen") }
            p != null && f.sharing -> FilledTonalButton(onClick = { actions.onPlaySong(f) }, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Play") }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Remove ${f.name}") }, onClick = { menu = false; actions.onRemove(f.id) })
            }
        }
    }
}

@Composable
private fun AddFriend(o: FriendsOverview, actions: FriendsActions) {
    val scheme = MaterialTheme.colorScheme
    var who by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(22.dp)).background(scheme.surfaceContainerHigh).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Add a friend", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        OutlinedTextField(who, { who = it }, singleLine = true, placeholder = { Text("Their username or friend link") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Button(onClick = { if (who.isNotBlank()) { actions.onAsk(who); who = "" } }, modifier = Modifier.fillMaxWidth()) { Text("Send request") }
        Text("Your friend link", fontSize = 13.sp, color = scheme.onSurfaceVariant)
        val link = FriendLink.forCode(o.me.code)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(link.removePrefix("https://"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(scheme.surface).padding(12.dp))
            FilledTonalButton(onClick = { actions.onShareLink(link) }) { Text("Share") }
        }
    }
}

@Composable
private fun RequestRow(p: Person, incoming: Boolean, actions: FriendsActions) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Avatar(p.name, 36)
        Text(if (incoming) p.name else "${p.name} · waiting", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        TextButton(onClick = { actions.onRemove(p.id) }) { Text(if (incoming) "Decline" else "Cancel") }
        if (incoming) Button(onClick = { actions.onAccept(p.id) }) { Text("Accept") }
    }
}

@Composable
private fun YouCard(o: FriendsOverview, actions: FriendsActions) {
    val scheme = MaterialTheme.colorScheme
    var name by remember(o.me.name) { mutableStateOf(o.me.name.orEmpty()) }
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(22.dp)).background(scheme.surfaceContainerHigh).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("You", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("Your name for friends") }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp))
            if (name.trim() != o.me.name.orEmpty()) FilledTonalButton(onClick = { actions.onSetName(name.trim()) }) { Text("Save") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Friends can see what I'm playing", modifier = Modifier.weight(1f))
            Switch(checked = o.me.share, onCheckedChange = actions.onSetShare)
        }
    }
}
