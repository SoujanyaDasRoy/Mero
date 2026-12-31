package com.mero.ui.friends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.data.friends.FriendLink
import com.mero.data.friends.FriendsMe
import com.mero.data.friends.Person
import com.mero.data.friends.Queued
import com.mero.data.friends.Together
import com.mero.data.friends.ago
import com.mero.data.friends.songFrom
import com.mero.domain.Song
import com.mero.ui.components.Artwork
import com.mero.ui.components.MeroSheet
import sh.calvin.reorderable.ReorderableColumn

/** What the Listening together sheet can do; MeroApp carries it out here or asks the friend whose music it is. */
class TogetherActions(
    val onEnd: () -> Unit,
    val onRemovePerson: (Person) -> Unit,
    val onInvite: () -> Unit,
    val onAddSongs: () -> Unit,
    val onControl: (Boolean) -> Unit,
    val onTakeOut: (Queued) -> Unit,
    val onMove: (Queued, Int) -> Unit,
)

/** Who is here and what plays next. For the one whose music it is also: putting someone out, and who may control it. */
@Composable
fun TogetherSheet(
    with: Together,
    me: FriendsMe,
    /** The site's clock, for how long someone has been here. */
    now: Long,
    next: List<Queued>,
    liked: Boolean,
    /** This phone may reorder the queue and take out any song. */
    control: Boolean,
    actions: TogetherActions,
    onClosed: () -> Unit,
) = MeroSheet(onClosed) { close ->
    val scheme = MaterialTheme.colorScheme
    val myName = me.name ?: me.username ?: "You"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Listening together", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        TextButton(onClick = { actions.onEnd(); close() }) { Text(if (with.following) "Leave" else "End", color = scheme.error, fontWeight = FontWeight.SemiBold) }
    }
    if (with.following) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatars(with.people.map { it.name to it.id } + (myName to null), 40, scheme.surfaceContainer)
            Lines("With ${with.person.name}", "${with.people.size + 1} listening", Modifier.weight(1f))
            FilledTonalButton(onClick = actions.onInvite, contentPadding = PaddingValues(horizontal = 16.dp)) { Labelled(Icons.Rounded.PersonAdd, "Invite") }
        }
    } else {
        with.people.forEach { p ->
            Row(Modifier.heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Avatar(p.name, p.id, 40)
                Lines(p.name, if (p.since > 0) "Joined " + ago(now - p.since) else "Listening", Modifier.weight(1f))
                TextButton(onClick = { actions.onRemovePerson(p) }) { Text("Remove", color = scheme.onSurfaceVariant) }
            }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(onClick = actions.onInvite, Modifier.weight(1f).height(48.dp)) { Labelled(Icons.Rounded.PersonAdd, "Invite") }
            Button(onClick = { actions.onAddSongs(); close() }, Modifier.weight(1f).height(48.dp)) { Labelled(Icons.Rounded.Add, "Add songs") }
        }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Friends can control", fontWeight = FontWeight.SemiBold)
                Text("Pause, skip and reorder. They can always add songs", fontSize = 13.sp, lineHeight = 17.sp, color = scheme.onSurfaceVariant)
            }
            Switch(me.control, actions.onControl, Modifier.semantics { contentDescription = "Friends can control" })
        }
    }
    Text("Up next", Modifier.padding(top = 18.dp, bottom = 4.dp), fontSize = 16.sp, fontWeight = FontWeight.Bold)
    if (next.isEmpty()) {
        Text("Nothing yet. Add a song you both like.", Modifier.padding(vertical = 8.dp), color = scheme.onSurfaceVariant)
    }
    val host = with.person.takeIf { with.following }
    // The same song twice in a queue is two rows.
    val rows = remember(next) { next.withIndex().map { (i, q) -> q to "${q.video}/${next.take(i).count { it.video == q.video }}" } }
    ReorderableColumn(rows, onSettle = { from, to -> actions.onMove(rows[from].first, to) }, Modifier.fillMaxWidth()) { _, (song, id), dragging ->
        key(id) {
            ReorderableItem {
                Row(
                    Modifier.fillMaxWidth().height(60.dp).background(if (dragging) scheme.surfaceContainerHighest else scheme.surfaceContainer, RoundedCornerShape(14.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (control) IconButton(onClick = {}, Modifier.width(28.dp).draggableHandle()) { Icon(Icons.Rounded.DragIndicator, "Move ${song.title}", tint = scheme.outline) }
                    Artwork(song.thumb, 44)
                    Lines(song.title, songFrom(song.by, me.id, host, with.people, liked), Modifier.weight(1f))
                    AddedBy(song.by, me, with.people)
                    if (control || (song.by != null && song.by == me.id)) {
                        IconButton(onClick = { actions.onTakeOut(song) }, Modifier.size(40.dp)) { Icon(Icons.Rounded.Close, "Take out ${song.title}", Modifier.size(20.dp), tint = scheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }
    if (with.following) {
        Button(onClick = { actions.onAddSongs(); close() }, Modifier.padding(top = 14.dp).fillMaxWidth().height(52.dp)) { Labelled(Icons.Rounded.Add, "Add songs") }
    }
}

/** The face beside a song someone added; nothing for the host's own list. */
@Composable
fun AddedBy(by: Long?, me: FriendsMe, people: List<Person>) {
    if (by == null) return
    if (by == me.id) Avatar(me.name ?: me.username ?: "You", null, 24) else people.find { it.id == by }?.let { Avatar(it.name, it.id, 24) }
}

/** This person's friend link as a code to scan, and as a link. */
@Composable
fun InviteSheet(me: FriendsMe, onShareLink: (String) -> Unit, onClosed: () -> Unit) = MeroSheet(onClosed) {
    val scheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val link = FriendLink.forCode(me.code)
    val code = remember(link) { Qr.of(link) }
    var copied by remember { mutableStateOf(false) }
    Text("Invite a friend", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text(
        "They scan this with their camera. Once you're friends, they can join your music.",
        Modifier.padding(top = 4.dp), fontSize = 14.sp, lineHeight = 19.sp, color = scheme.onSurfaceVariant,
    )
    // White behind and dark on top in every theme: cameras expect it.
    Box(Modifier.padding(top = 20.dp, bottom = 14.dp).align(Alignment.CenterHorizontally).clip(RoundedCornerShape(24.dp)).background(Color.White).padding(18.dp)) {
        Canvas(Modifier.size(212.dp).semantics { contentDescription = "QR code with your friend link" }) {
            val s = size.width / Qr.SIZE
            code.forEachIndexed { r, row -> row.forEachIndexed { c, dark -> if (dark) drawRect(Color(0xFF1D1230), Offset(c * s, r * s), Size(s + 0.5f, s + 0.5f)) } }
        }
    }
    (me.username?.let { "@$it" } ?: me.name)?.let { name -> Row(Modifier.align(Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Avatar(me.name ?: name, null, 24)
        Text("You're $name on Mero", fontSize = 14.sp, color = scheme.onSurfaceVariant)
    } }
    Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { onShareLink(link) }, Modifier.weight(1f).height(50.dp)) { Labelled(Icons.Rounded.Share, "Share link") }
        FilledTonalButton(onClick = { clipboard.setText(AnnotatedString(link)); copied = true }, Modifier.weight(1f).height(50.dp)) { Text(if (copied) "Copied" else "Copy link", fontWeight = FontWeight.SemiBold) }
    }
}

/** A song of one's own tapped while a friend's music plays: theirs too, or leave. */
@Composable
fun OwnSongSheet(song: Song, host: Person, onAdd: () -> Unit, onLeave: () -> Unit, onClosed: () -> Unit) = MeroSheet(onClosed) { close ->
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Artwork(song.thumbnailUrl, 56, radius = 14)
        Title("Play ${song.title}?", if (song.isYouTube) "You're listening with ${host.name}." else "It's only on your phone, so ${host.name} can't hear it.")
    }
    Spacer(Modifier.height(20.dp))
    if (song.isYouTube) Big(Icons.Rounded.QueueMusic, "Add to ${host.name}'s queue") { onAdd(); close() }
    Quiet("Leave and play it") { onLeave(); close() }
}

/** It is over: the friend ended it, or ([left]) this person did. */
@Composable
fun EndedSheet(host: Person, songs: Int, left: Boolean, canGoBack: Boolean, onKeep: () -> Unit, onBack: () -> Unit, onClosed: () -> Unit) = MeroSheet(onClosed) { close ->
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Avatar(host.name, host.id, 48)
        Title(
            if (left) "You left ${host.name}'s music" else "${host.name} stopped listening together",
            if (songs == 0) "You're listening on your own again." else "You heard $songs ${if (songs == 1) "song" else "songs"} with ${host.name}.",
        )
    }
    Spacer(Modifier.height(20.dp))
    Big(Icons.Rounded.PlayArrow, "Keep playing on my own") { onKeep(); close() }
    if (canGoBack) Quiet("Back to my music") { onBack(); close() }
}

/** Something that just happened, at the foot of whatever is open: a friend's doing with the way to undo it, or the person's own. */
@Composable
fun FriendNote(who: Person?, text: String, onUndo: (() -> Unit)?, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(24.dp), color = scheme.surfaceContainerHighest, shadowElevation = 8.dp) {
        Row(Modifier.heightIn(min = 56.dp).padding(start = if (who != null) 12.dp else 18.dp, end = if (onUndo != null) 6.dp else 18.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (who != null) Avatar(who.name, who.id, 32)
            Text(text, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (onUndo != null) TextButton(onClick = onUndo) { Text("Undo", fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
internal fun Lines(title: String, line: String, modifier: Modifier = Modifier) = Column(modifier) {
    Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(line, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Title(title: String, line: String) = Column {
    Text(title, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
    Text(line, Modifier.padding(top = 3.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Labelled(icon: ImageVector, text: String) {
    Icon(icon, null, Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun ColumnScope.Big(icon: ImageVector, text: String, onClick: () -> Unit) =
    Button(onClick, Modifier.padding(bottom = 10.dp).fillMaxWidth().height(52.dp)) { Labelled(icon, text) }

@Composable
private fun ColumnScope.Quiet(text: String, onClick: () -> Unit) =
    FilledTonalButton(onClick, Modifier.fillMaxWidth().height(52.dp)) { Text(text, fontWeight = FontWeight.SemiBold) }
