package com.mero.ui.playlist

import androidx.compose.foundation.background
import com.mero.ui.components.clickableScaled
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.HeartBroken
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.GroupRemove
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.data.db.PlaylistSummary
import com.mero.data.db.SmartPlaylistSummary
import com.mero.domain.Song
import com.mero.domain.asClock
import com.mero.ui.components.Artwork
import com.mero.ui.components.MeroChip

/* ------------------------- list of playlists ------------------------- */

@Composable
fun PlaylistsTab(
    playlists: List<PlaylistSummary>,
    smartPlaylists: List<SmartPlaylistSummary>,
    onOpen: (String) -> Unit,
    onOpenSmart: (String) -> Unit,
    onCreate: (String) -> Unit,
    onCreateSmart: (String, String, Int, String) -> Unit,
    contentPadding: PaddingValues,
) {
    val scheme = MaterialTheme.colorScheme
    var creating by remember { mutableStateOf(false) }
    var creatingSmart by remember { mutableStateOf(false) }

    if (creating) {
        NamePlaylistDialog(
            title = "New playlist",
            initial = "",
            confirmLabel = "Create",
            onDismiss = { creating = false },
            onConfirm = { name -> creating = false; onCreate(name) },
        )
    }
    if (creatingSmart) {
        SmartPlaylistDialog(
            onDismiss = { creatingSmart = false },
            onConfirm = { name, rule, minPlays, artist ->
                creatingSmart = false
                onCreateSmart(name, rule, minPlays, artist)
            },
        )
    }

    LazyColumn(contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clickableScaled { creating = true }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(scheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Add, null, tint = scheme.onPrimaryContainer)
                }
                Text("New playlist", fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clickableScaled { creatingSmart = true }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(scheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Shuffle, null, tint = scheme.onSecondaryContainer) }
                Column {
                    Text("New smart playlist", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text("Auto-updating rules", fontSize = 13.sp, color = scheme.onSurfaceVariant)
                }
            }
        }

        items(smartPlaylists, key = { it.id }) { smart ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clickableScaled { onOpenSmart(smart.id) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Artwork(null, 48, icon = Icons.Rounded.Shuffle)
                Column(Modifier.weight(1f)) {
                    Text(smart.name, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${smart.trackCount} tracks · ${smartRuleLabel(smart.rule)}", fontSize = 13.sp, color = scheme.onSurfaceVariant)
                }
            }
        }

        if (playlists.isEmpty() && smartPlaylists.isEmpty()) {
            item {
                Text(
                    "No playlists yet.\nCreate one, then open it and tap Add songs.",
                    Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }

        items(playlists, key = { it.id }) { playlist ->
            Row(
                Modifier
                    .animateItem()
                    .fillMaxWidth()
                    .height(64.dp)
                    .clickableScaled { onOpen(playlist.id) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Artwork(playlist.displayArtwork, 48, icon = Icons.Rounded.QueueMusic)
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            playlist.name,
                            Modifier.weight(1f, fill = false),
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (playlist.groupCode != null) {
                            Icon(
                                Icons.Rounded.Group,
                                "Group playlist",
                                Modifier.padding(start = 6.dp).size(16.dp),
                                tint = scheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        "${playlist.trackCount} " +
                            if (playlist.trackCount == 1) "song" else "songs",
                        fontSize = 13.sp,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun smartRuleLabel(rule: String): String = when (rule) {
    "most" -> "Most played"
    "recent" -> "Recently played"
    "liked" -> "Liked"
    "downloads" -> "Downloads"
    else -> "Custom rules"
}

@Composable
internal fun SmartPlaylistDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String, Int, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var rule by remember { mutableStateOf("most") }
    var minPlays by remember { mutableStateOf("3") }
    var artist by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New smart playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("most" to "Most played", "recent" to "Recent", "liked" to "Liked", "downloads" to "Downloads", "custom" to "Custom")
                        .forEach { (value, label) ->
                            MeroChip(label, rule == value, onClick = { rule = value })
                        }
                }
                if (rule == "custom") {
                    OutlinedTextField(
                        minPlays,
                        { minPlays = it.filter(Char::isDigit) },
                        singleLine = true,
                        label = { Text("Minimum plays") },
                    )
                    OutlinedTextField(
                        artist,
                        { artist = it },
                        singleLine = true,
                        label = { Text("Artist contains (optional)") },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name, rule, minPlays.toIntOrNull() ?: 0, artist) },
                enabled = name.isNotBlank(),
            ) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/* --------------------------- one playlist --------------------------- */

@Composable
fun PlaylistDetailScreen(
    name: String,
    description: String?,
    coverUri: String?,
    songs: List<Song>,
    nowPlayingId: String?,
    onBack: () -> Unit,
    onPlay: (Song) -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    /** The song menu, so a playlist song can be queued, liked, shared or taken out of the playlist. */
    onSongMore: ((Song) -> Unit)? = null,
    onRename: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onPickCover: () -> Unit,
    onClearCover: () -> Unit,
    /** Null for playlists nobody edits by hand — smart playlists fill themselves. */
    onAddSongs: (() -> Unit)?,
    onDelete: () -> Unit,
    /** Null where sharing makes no sense: smart playlists change by themselves. */
    onShare: (() -> Unit)? = null,
    /** A group playlist: friends add and remove songs too (GroupSync). */
    isGroup: Boolean = false,
    /** The last sync failed: say so, with a way to try again. */
    notSynced: Boolean = false,
    onRetrySync: () -> Unit = {},
    /** Null where a playlist can't become a group (smart playlists). */
    onMakeGroup: (() -> Unit)? = null,
    onInvite: () -> Unit = {},
    onLeave: () -> Unit = {},
    /** Kept out of what Mero learns this person likes; null where that makes no sense (smart playlists). */
    quiet: Boolean = false,
    onQuiet: ((Boolean) -> Unit)? = null,
    order: com.mero.data.SongOrder,
    orders: List<com.mero.data.SongOrder> = com.mero.data.SongOrder.added,
    /** The first track added, whichever is on top: the same cover the Library shows. */
    firstCover: String?,
    onOrder: (com.mero.data.SongOrder) -> Unit,
    contentPadding: PaddingValues,
) {
    val scheme = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    var confirmingGroup by remember { mutableStateOf(false) }
    var confirmingLeave by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var describing by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    com.mero.ui.components.HideKeyboardWhen(menuOpen)

    if (renaming) {
        NamePlaylistDialog(
            title = "Rename playlist",
            initial = name,
            confirmLabel = "Rename",
            onDismiss = { renaming = false },
            onConfirm = { renaming = false; onRename(it) },
        )
    }
    if (describing) {
        NamePlaylistDialog(
            title = "Description",
            initial = description.orEmpty(),
            confirmLabel = "Save",
            onDismiss = { describing = false },
            onConfirm = { describing = false; onDescriptionChange(it) },
            allowEmpty = true,
        )
    }
    if (confirmingGroup) {
        AlertDialog(
            onDismissRequest = { confirmingGroup = false },
            title = { Text("Make it a group playlist?") },
            text = { Text("Anyone you send the link to can add and remove songs, and everyone's copy stays the same.") },
            confirmButton = {
                TextButton(onClick = { confirmingGroup = false; onMakeGroup?.invoke() }) { Text("Make group") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingGroup = false }) { Text("Cancel") }
            },
        )
    }
    if (confirmingLeave) {
        AlertDialog(
            onDismissRequest = { confirmingLeave = false },
            title = { Text("Leave this group?") },
            text = { Text("Your songs stay here as an ordinary playlist.") },
            confirmButton = {
                TextButton(onClick = { confirmingLeave = false; onLeave() }) { Text("Leave") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingLeave = false }) { Text("Cancel") }
            },
        )
    }
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete \"$name\"?") },
            text = { Text("The playlist goes away. The songs themselves aren't affected.") },
            confirmButton = {
                TextButton(onClick = { confirmingDelete = false; onDelete() }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text("Cancel") }
            },
        )
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text(
                name,
                Modifier.weight(1f),
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Rounded.MoreVert, "More", tint = scheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (onShare != null) {
                        DropdownMenuItem(
                            text = { Text("Share playlist") },
                            leadingIcon = { Icon(Icons.Rounded.Share, null) },
                            onClick = { menuOpen = false; onShare() },
                        )
                    }
                    if (isGroup) {
                        DropdownMenuItem(
                            text = { Text("Invite friends") },
                            leadingIcon = { Icon(Icons.Rounded.PersonAdd, null) },
                            onClick = { menuOpen = false; onInvite() },
                        )
                        DropdownMenuItem(
                            text = { Text("Leave group") },
                            leadingIcon = { Icon(Icons.Rounded.GroupRemove, null) },
                            onClick = { menuOpen = false; confirmingLeave = true },
                        )
                    } else if (onMakeGroup != null) {
                        DropdownMenuItem(
                            text = { Text("Make it a group playlist") },
                            leadingIcon = { Icon(Icons.Rounded.Group, null) },
                            onClick = { menuOpen = false; confirmingGroup = true },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                        onClick = { menuOpen = false; renaming = true },
                    )
                    DropdownMenuItem(
                        text = { Text(if (description.isNullOrBlank()) "Add a description" else "Edit description") },
                        leadingIcon = { Icon(Icons.Rounded.Notes, null) },
                        onClick = { menuOpen = false; describing = true },
                    )
                    DropdownMenuItem(
                        text = { Text("Change cover") },
                        leadingIcon = { Icon(Icons.Rounded.Image, null) },
                        onClick = { menuOpen = false; onPickCover() },
                    )
                    if (coverUri != null) {
                        DropdownMenuItem(
                            text = { Text("Use the first track's cover") },
                            leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                            onClick = { menuOpen = false; onClearCover() },
                        )
                    }
                    if (onQuiet != null) {
                        DropdownMenuItem(
                            text = { Text(if (quiet) "Use for my taste again" else "Don't use for my taste") },
                            leadingIcon = { Icon(if (quiet) Icons.Rounded.Favorite else Icons.Rounded.HeartBroken, null) },
                            onClick = { menuOpen = false; onQuiet(!quiet) },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Delete playlist") },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                        onClick = { menuOpen = false; confirmingDelete = true },
                    )
                }
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
        ) {
            item {
                // The cover the user chose, or the first track's. Tapping it
                // is the obvious way to change it, so it is also the way.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Artwork(
                        coverUri ?: firstCover,
                        size = 168,
                        radius = 20,
                        icon = Icons.Rounded.QueueMusic,
                        modifier = Modifier.clickableScaled(onClick = onPickCover),
                    )
                    Row(
                        Modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            name,
                            Modifier.weight(1f, fill = false),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isGroup) {
                            Icon(
                                Icons.Rounded.Group,
                                "Group playlist",
                                Modifier.padding(start = 6.dp).size(16.dp),
                                tint = scheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        songs.size.toString() + if (songs.size == 1) " song" else " songs",
                        Modifier.padding(top = 2.dp),
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                    )
                    if (isGroup && notSynced) {
                        Row(
                            Modifier.padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Not synced yet", fontSize = 12.sp, color = scheme.error)
                            TextButton(onClick = onRetrySync) { Text("Retry") }
                        }
                    }
                    if (!description.isNullOrBlank()) {
                        Text(
                            description,
                            Modifier
                                .padding(start = 28.dp, end = 28.dp, top = 8.dp)
                                .clickableScaled { describing = true },
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onPlayAll,
                        enabled = songs.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = scheme.primary,
                            contentColor = scheme.onPrimary,
                        ),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Play", fontWeight = FontWeight.Medium)
                    }
                    Button(
                        onClick = onShuffle,
                        enabled = songs.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = scheme.secondaryContainer,
                            contentColor = scheme.onSecondaryContainer,
                        ),
                    ) {
                        Icon(Icons.Rounded.Shuffle, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Shuffle", fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Only where there is no Add songs row to point at — smart playlists,
            // which fill themselves and never show one.
            if (songs.isEmpty() && onAddSongs == null) {
                item {
                    Text(
                        "Nothing matches this playlist's rules yet.",
                        Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            if (onAddSongs != null) {
                item(key = "add-songs") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickableScaled(onClick = onAddSongs)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(scheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Add, null, tint = scheme.onPrimaryContainer)
                        }
                        Column {
                            Text("Add songs", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                if (songs.isEmpty()) {
                                    "Search, or pick from music on this phone"
                                } else {
                                    "Search or add from this phone"
                                },
                                fontSize = 12.sp,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (songs.size > 1) {
                item(key = "sort") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                        com.mero.ui.components.SortButton(order, onOrder, choices = orders)
                    }
                }
            }
            items(songs, key = { it.id }) { song ->
                com.mero.ui.components.SongGestures(
                    song = song,
                    onClick = { onPlay(song) },
                    onMore = onSongMore?.let { more -> { more(song) } },
                    height = 64.dp,
                    modifier = Modifier.animateItem().padding(start = 16.dp, end = 8.dp),
                ) {
                Row(
                    Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Artwork(song.thumbnailUrl, 48)
                    Column(Modifier.weight(1f)) {
                        Text(
                            song.title,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (song.id == nowPlayingId) scheme.primary else scheme.onSurface,
                        )
                        Text(
                            "${song.artist} · ${song.durationSec.asClock()}",
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (onSongMore != null) {
                        IconButton(onClick = { onSongMore(song) }) {
                            Icon(Icons.Rounded.MoreVert, "More", tint = scheme.onSurfaceVariant)
                        }
                    }
                }
                }
            }
        }
    }
}

/* ----------------------- add a song to a playlist ----------------------- */

@Composable
fun AddToPlaylistSheet(
    /** What is being added, under the sheet's title: a song's name, or "15 songs from …". */
    what: String,
    playlists: List<PlaylistSummary>,
    onAdd: (String) -> Unit,
    onCreateAndAdd: (String) -> Unit,
    onClose: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var creating by remember { mutableStateOf(false) }
    com.mero.ui.components.HideKeyboardWhen()

    if (creating) {
        NamePlaylistDialog(
            title = "New playlist",
            initial = "",
            confirmLabel = "Create and add",
            onDismiss = { creating = false },
            onConfirm = { name -> creating = false; onCreateAndAdd(name) },
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(scheme.surfaceContainer),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close") }
            Column(Modifier.weight(1f)) {
                Text("Add to playlist", fontSize = 18.sp, fontWeight = FontWeight.Medium)
                Text(
                    what,
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        LazyColumn {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .clickableScaled { creating = true }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(scheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.PlaylistAdd, null, tint = scheme.onPrimaryContainer)
                    }
                    Text("New playlist", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                }
            }
            items(playlists, key = { it.id }) { playlist ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .clickableScaled { onAdd(playlist.id) }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Artwork(playlist.displayArtwork, 44, icon = Icons.Rounded.QueueMusic)
                    Column(Modifier.weight(1f)) {
                        Text(playlist.name, fontSize = 16.sp, maxLines = 1)
                        Text(
                            "${playlist.trackCount} " +
                                if (playlist.trackCount == 1) "song" else "songs",
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NamePlaylistDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    /** A description may be cleared; a name may not. */
    allowEmpty: Boolean = false,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = !allowEmpty,
                minLines = if (allowEmpty) 2 else 1,
                label = { Text(if (allowEmpty) "Description" else "Name") },
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text) },
                enabled = allowEmpty || text.isNotBlank(),
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
