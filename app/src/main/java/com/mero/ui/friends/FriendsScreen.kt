package com.mero.ui.friends

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.ui.components.pane
import com.mero.data.friends.Friend
import com.mero.data.friends.FriendLink
import com.mero.data.friends.FriendsOverview
import com.mero.data.friends.Person
import com.mero.data.friends.Presence
import com.mero.domain.asClock
import com.mero.data.friends.ago
import com.mero.data.friends.listeningWithYou
import com.mero.ui.components.Artwork
import com.mero.ui.components.BigButton
import com.mero.ui.components.MeroSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the Friends screen can ask for; MeroApp runs each against the site and says so when one fails. */
data class FriendsActions(
    val onBack: () -> Unit,
    val onTurnOnMeroId: () -> Unit,
    /** Sends a request; what to tell the person when it fails, or null. */
    val onAsk: suspend (String) -> String?,
    val onAccept: (Long) -> Unit,
    val onRemove: (Long) -> Unit,
    val onListenAlong: (Friend) -> Unit,
    val onAllowListen: (Long) -> Unit,
    val onEndListen: (Long) -> Unit,
    val onPlaySong: (Friend) -> Unit,
    val onShareLink: (String) -> Unit,
    val onSetName: (String) -> Unit,
    val onSetShare: (Boolean) -> Unit,
    val onSetOpen: (Boolean) -> Unit,
)

/**
 * Friends: whoever wants something first, then a card for each friend playing now, then a row for everyone else.
 * Adding a friend, one friend's details, and your own name and privacy each open in a sheet.
 */
@Composable
fun FriendsScreen(overview: FriendsOverview?, signedIn: Boolean, actions: FriendsActions, contentPadding: PaddingValues) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var inviting by rememberSaveable { mutableStateOf(false) }
    var you by rememberSaveable { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf<Long?>(null) }
    val scheme = MaterialTheme.colorScheme
    val ready = overview?.takeIf { signedIn }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
    ) {
        item(key = "top") {
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Text("Friends", Modifier.weight(1f), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                if (ready != null) {
                    IconButton(onClick = { inviting = true }) { Icon(Icons.Rounded.QrCode2, "Invite with a QR code") }
                    IconButton(onClick = { adding = true }) { Icon(Icons.Rounded.PersonAdd, "Add a friend") }
                    IconButton(onClick = { you = true }) { Avatar(ready.me.name ?: ready.me.username ?: "You", null, 32) }
                }
            }
        }
        if (!signedIn) {
            item(key = "off") {
                Empty(
                    "Listen with friends",
                    "See what friends are playing and listen along. This uses a Mero ID, which also keeps your library safe. No email, no Google account.",
                ) { BigButton("Turn on Mero ID", actions.onTurnOnMeroId) }
            }
            return@LazyColumn
        }
        if (overview == null) {
            item(key = "wait") { Text("Looking for your friends…", Modifier.padding(8.dp), color = scheme.onSurfaceVariant) }
            return@LazyColumn
        }

        item(key = "open") { LetJoin(overview.me.open, actions.onSetOpen) }
        items(overview.listenAsks, key = { "ask" + it.id }) { p ->
            Box(Modifier.animateItem()) {
                AskRow(p, "${p.name} wants to listen with you", "They'll hear what you play", "Let them", "Not now", { actions.onAllowListen(p.id) }) { actions.onEndListen(p.id) }
            }
        }
        items(overview.incoming, key = { "in" + it.id }) { p ->
            Box(Modifier.animateItem()) {
                AskRow(p, "${p.name} wants to be friends", p.username?.let { "@$it" }, "Accept", "Decline", { actions.onAccept(p.id) }) { actions.onRemove(p.id) }
            }
        }
        if (overview.listeners.isNotEmpty()) {
            item(key = "listeners") {
                Column(Modifier.animateItem().padding(bottom = 12.dp).fillMaxWidth().clip(CARD).background(scheme.surfaceContainerHigh.pane()).padding(vertical = 8.dp)) {
                    val line = listeningWithYou(overview.listeners).orEmpty()
                    val one = overview.listeners.size == 1
                    if (!one) Text(line, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), fontWeight = FontWeight.SemiBold)
                    overview.listeners.forEach { p ->
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Avatar(p.name, p.id, 32)
                            Text(if (one) line else p.name, Modifier.weight(1f), fontWeight = if (one) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            TextButton(onClick = { actions.onEndListen(p.id) }) { Text("Stop") }
                        }
                    }
                }
            }
        }

        // Whoever you listen with stays on top, their music paused or not.
        val with = overview.following?.host?.id
        val live = overview.friends.filter { it.id == with || overview.isLive(it) }.sortedByDescending { it.id == with }
        val rest = (overview.friends - live.toSet()).sortedByDescending { it.presence?.at ?: 0 }
        if (overview.friends.isEmpty()) {
            item(key = "none") {
                Empty("No friends here yet", "Send your link to someone who uses Mero. When they open it, they can add you.") {
                    BigButton("Share my link") { actions.onShareLink(FriendLink.forCode(overview.me.code)) }
                    TextButton(onClick = { adding = true }, Modifier.fillMaxWidth()) { Text("Find them by username") }
                }
            }
        }
        if (live.isNotEmpty()) item(key = "live-head") { Heading("Listening now") }
        items(live, key = { "f" + it.id }) { Box(Modifier.animateItem()) { LiveCard(it, overview, actions) { opened = it.id } } }
        if (rest.isNotEmpty()) item(key = "rest-head") { Heading(if (live.isEmpty()) "Your friends" else "Earlier") }
        items(rest, key = { "f" + it.id }) { Box(Modifier.animateItem()) { FriendRow(it, overview, actions) { opened = it.id } } }
    }

    if (ready == null) return
    if (adding) AddFriendSheet(ready, actions) { adding = false }
    if (inviting) InviteSheet(ready.me, actions.onShareLink) { inviting = false }
    if (you) YouSheet(ready, actions) { you = false }
    ready.friends.find { it.id == opened }?.let { f -> FriendSheet(f, ready, actions) { opened = null } }
}

private val CARD = RoundedCornerShape(22.dp)

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(top = 10.dp, bottom = 8.dp), fontSize = 16.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Empty(title: String, line: String, buttons: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 56.dp, start = 12.dp, end = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.Group, null, Modifier.size(56.dp), tint = scheme.primary)
        Text(title, Modifier.padding(top = 16.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(line, Modifier.padding(top = 6.dp, bottom = 22.dp), color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
        buttons()
    }
}

/** The one switch: whether friends hear this music without asking. */
@Composable
private fun LetJoin(on: Boolean, onChange: (Boolean) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(CARD).background(scheme.surfaceContainerHigh.pane())
            .toggleable(on, role = Role.Switch, onValueChange = onChange).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(scheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Headphones, null, Modifier.size(22.dp), tint = scheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f)) {
            Text("Let friends join", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(if (on) "Friends can hear what you play" else "Off. Friends have to ask first", fontSize = 13.sp, color = scheme.onSurfaceVariant)
        }
        Switch(on, onCheckedChange = null)
    }
}

/** Someone waiting for an answer. */
@Composable
private fun AskRow(p: Person, title: String, line: String?, yes: String, no: String, onYes: () -> Unit, onNo: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(CARD).background(scheme.primaryContainer).padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(p.name, p.id, 42)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 19.sp, color = scheme.onPrimaryContainer, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (line != null) Text(line, fontSize = 13.sp, color = scheme.onPrimaryContainer.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onNo) { Icon(Icons.Rounded.Close, no, tint = scheme.onPrimaryContainer) }
        Button(onClick = onYes, contentPadding = PaddingValues(horizontal = 16.dp)) { Text(yes) }
    }
}

/** A friend playing now, or the one you listen with: their song, and Join (or the way out). */
@Composable
private fun LiveCard(f: Friend, o: FriendsOverview, actions: FriendsActions, onOpen: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val p = f.presence
    val with = o.following?.takeIf { it.host.id == f.id }
    Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(CARD).background(scheme.surfaceContainerHigh.pane()).clickable(onClick = onOpen).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Artwork(p?.thumb, 76, radius = 16)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Avatar(f.name, f.id, 20)
                    Text(if (p != null && o.isLive(f)) f.name + ", now at " + spot(p, o.now) else f.name, fontSize = 13.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(p?.title ?: "Nothing playing", Modifier.padding(top = 3.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (p != null) Text(p.artist, fontSize = 13.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (o.isLive(f)) Icon(Icons.Rounded.GraphicEq, "Playing", Modifier.size(22.dp), tint = scheme.primary)
        }
        Spacer(Modifier.height(12.dp))
        if (with == null) {
            Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when { !f.open -> "Asks before you join"; f.listening == 1 -> "1 friend is listening"; f.listening > 1 -> "${f.listening} friends are listening"; else -> "Join in at this very moment" },
                    Modifier.weight(1f), fontSize = 13.sp, color = scheme.onSurfaceVariant,
                )
                if (f.open) Button(onClick = { actions.onListenAlong(f) }) { IconAndText(Icons.Rounded.Headphones, "Join") }
                else FilledTonalButton(onClick = { actions.onListenAlong(f) }) { Text("Ask to join", fontWeight = FontWeight.SemiBold) }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (with.accepted) "You're listening together" else "Asked. Waiting for ${f.name}", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = scheme.primary)
                FilledTonalButton(onClick = { actions.onEndListen(f.id) }) { Text(if (with.accepted) "Leave" else "Cancel") }
            }
        }
    }
}

/** Where in the song they are, counting on by itself between looks at the site. */
@Composable
private fun spot(p: Presence, now: Long): String {
    val ms by produceState(p.positionMs + (now - p.at), p, now) {
        while (true) { delay(1_000); value += 1_000 }
    }
    return (ms.coerceIn(0, p.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE) / 1000).toInt().asClock()
}

private fun lastPlayed(f: Friend, o: FriendsOverview) = when {
    !f.sharing -> "Listens privately"
    f.presence == null -> "Hasn't played anything yet"
    else -> f.presence.title + ", " + ago(o.now - f.presence.at)
}

/** Everyone else: what they played last, and a cover that plays it. */
@Composable
private fun FriendRow(f: Friend, o: FriendsOverview, actions: FriendsActions, onOpen: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onOpen).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(f.name, f.id, 44)
        Column(Modifier.weight(1f)) {
            Text(f.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(lastPlayed(f, o), fontSize = 13.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (f.sharing && f.presence != null) CoverPlay(f, 48, actions)
    }
}

/** The cover of a friend's last song, with a play sign on it. */
@Composable
private fun CoverPlay(f: Friend, size: Int, actions: FriendsActions) = Box(
    Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Play ${f.presence?.title}") { actions.onPlaySong(f) },
    contentAlignment = Alignment.Center,
) {
    Artwork(f.presence?.thumb, size, radius = 12)
    Box(Modifier.size(size.dp).background(Color.Black.copy(alpha = 0.35f)))
    Icon(Icons.Rounded.PlayArrow, "Play", Modifier.size(24.dp), tint = Color.White)
}

@Composable
private fun IconAndText(icon: ImageVector, text: String) {
    Icon(icon, null, Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(text, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun SheetTitle(title: String, line: String? = null) {
    Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    if (line != null) Text(line, Modifier.padding(top = 4.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun AddFriendSheet(o: FriendsOverview, actions: FriendsActions, onClosed: () -> Unit) = MeroSheet(onClosed) {
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val link = FriendLink.forCode(o.me.code)
    var copied by remember { mutableStateOf(false) }
    var who by rememberSaveable { mutableStateOf("") }
    var asking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun ask() {
        if (who.isBlank() || asking) return
        asking = true
        scope.launch {
            problem = actions.onAsk(who)
            if (problem == null) who = ""
            asking = false
        }
    }
    SheetTitle("Add a friend", "Send your link. When they open it, they can add you.")
    Spacer(Modifier.height(18.dp))
    Button(onClick = { actions.onShareLink(link) }, Modifier.fillMaxWidth().height(52.dp)) { IconAndText(Icons.Rounded.Share, "Share my link") }
    Spacer(Modifier.height(8.dp))
    FilledTonalButton(onClick = { clipboard.setText(AnnotatedString(link)); copied = true }, Modifier.fillMaxWidth().height(52.dp)) {
        IconAndText(Icons.Rounded.ContentCopy, if (copied) "Copied" else "Copy link")
    }
    Text("Or find them", Modifier.padding(top = 24.dp, bottom = 8.dp), fontSize = 16.sp, fontWeight = FontWeight.Bold)
    OutlinedTextField(
        who, { who = it; problem = null },
        Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text("Username or link") },
        shape = RoundedCornerShape(26.dp),
        isError = problem != null,
        supportingText = problem?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { ask() }),
        trailingIcon = {
            Button(onClick = ::ask, Modifier.padding(end = 6.dp), enabled = who.isNotBlank() && !asking, contentPadding = PaddingValues(horizontal = 18.dp)) { Text("Add") }
        },
    )
    if (o.outgoing.isNotEmpty()) {
        Text("Waiting for", Modifier.padding(top = 20.dp, bottom = 4.dp), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        o.outgoing.forEach { p ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Avatar(p.name, p.id, 40)
                Text(p.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { actions.onRemove(p.id) }) { Text("Cancel", color = scheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun FriendSheet(f: Friend, o: FriendsOverview, actions: FriendsActions, onClosed: () -> Unit) = MeroSheet(onClosed) { close ->
    val scheme = MaterialTheme.colorScheme
    var sure by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Avatar(f.name, f.id, 56)
        Column(Modifier.weight(1f)) {
            Text(f.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (f.username != null) Text("@" + f.username, fontSize = 14.sp, color = scheme.onSurfaceVariant)
        }
    }
    Spacer(Modifier.height(18.dp))
    val p = f.presence
    if (p != null && f.sharing) {
        Row(
            Modifier.fillMaxWidth().clip(CARD).background(scheme.surfaceContainerHigh.pane()).clickable { actions.onPlaySong(f); close() }.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (o.isLive(f)) "Playing now" else "Played " + ago(o.now - p.at), fontSize = 13.sp, color = scheme.onSurfaceVariant)
                Text(p.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.artist, fontSize = 13.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            CoverPlay(f, 56, actions)
        }
    } else {
        Text(lastPlayed(f, o), color = scheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(14.dp))
    if (!sure) {
        TextButton(onClick = { sure = true }, Modifier.fillMaxWidth()) { Text("Remove ${f.name}", color = scheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    } else {
        Text("Remove ${f.name}? You'll stop seeing what each other plays.", Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { sure = false }, Modifier.weight(1f).height(52.dp)) { Text("Keep") }
            Button(
                onClick = { actions.onRemove(f.id); close() },
                Modifier.weight(1f).height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = scheme.error, contentColor = scheme.onError),
            ) { Text("Remove") }
        }
    }
}

@Composable
private fun YouSheet(o: FriendsOverview, actions: FriendsActions, onClosed: () -> Unit) = MeroSheet(onClosed) { close ->
    var name by rememberSaveable { mutableStateOf(o.me.name.orEmpty()) }
    SheetTitle("You", o.me.username?.let { "Friends find you as @$it" })
    Spacer(Modifier.height(16.dp))
    OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Your name for friends") }, shape = RoundedCornerShape(18.dp))
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Friends can see what I'm playing", fontWeight = FontWeight.SemiBold)
            Text("Off, nobody can join your music", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = o.me.share, onCheckedChange = actions.onSetShare)
    }
    BigButton("Done") {
        if (name.isNotBlank() && name.trim() != o.me.name.orEmpty()) actions.onSetName(name.trim())
        close()
    }
}
