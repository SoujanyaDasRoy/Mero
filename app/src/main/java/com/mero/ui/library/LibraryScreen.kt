package com.mero.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import com.mero.ui.components.Motion
import com.mero.ui.components.Artwork
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.Button
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.domain.Song
import com.mero.data.db.SmartPlaylistSummary
import com.mero.ui.components.SongRow

/** The Library's home, then one page per collection; [selectedTab] says which is open. */
const val LIBRARY_HOME = "Playlists"

@Composable
fun LibraryScreen(
    selectedTab: String,
    onTabChange: (String) -> Unit,
    liked: List<Song>,
    recentlyPlayed: List<Song>,
    mostPlayed: List<Song>,
    downloads: List<Song>,
    onDevice: List<Song>,
    onAddFromPhone: () -> Unit,
    playlists: List<com.mero.data.db.PlaylistSummary>,
    smartPlaylists: List<SmartPlaylistSummary>,
    onOpenPlaylist: (String) -> Unit,
    onOpenSmartPlaylist: (String) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onImport: () -> Unit,
    onCreateSmartPlaylist: (String, String, Int, String) -> Unit,
    onSongMore: (Song) -> Unit,
    nowPlayingId: String?,
    onSongClick: (Song) -> Unit,
    onSettingsClick: () -> Unit,
    onBrowse: () -> Unit,
    /** Play a whole collection from the top, or shuffled. */
    onPlayAll: (List<Song>, Boolean) -> Unit = { _, _ -> },
    /** The chosen order of a collection, or null where there is nothing to choose. */
    orderOf: (tab: String) -> com.mero.data.SongOrder? = { null },
    onOrder: (tab: String, com.mero.data.SongOrder) -> Unit = { _, _ -> },
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val tiles = libraryTiles(liked, downloads, recentlyPlayed, mostPlayed, onDevice)
    val open = tiles.firstOrNull { it.tab == selectedTab }
    // Back on a collection returns to the Library's home, one step at a time.
    androidx.activity.compose.BackHandler(enabled = open != null) { onTabChange(LIBRARY_HOME) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(PlaylistSort.Recent) }
    var asGrid by rememberSaveable { mutableStateOf(true) }
    var naming by remember { mutableStateOf(false) }
    var makingSmart by remember { mutableStateOf(false) }
    if (naming) {
        NewPlaylistDialog(
            onDismiss = { naming = false },
            onConfirm = { naming = false; onCreatePlaylist(it) },
        )
    }
    if (makingSmart) {
        com.mero.ui.playlist.SmartPlaylistDialog(
            onDismiss = { makingSmart = false },
            onConfirm = { name, rule, min, artist -> makingSmart = false; onCreateSmartPlaylist(name, rule, min, artist) },
        )
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(72.dp).padding(start = if (open == null) 16.dp else 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (open != null) {
                IconButton(onClick = { onTabChange(LIBRARY_HOME) }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to library")
                }
            }
            Column(Modifier.weight(1f)) {
                Text(open?.label ?: "Library", fontSize = if (open == null) 26.sp else 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (open == null) {
                    Text(
                        summaryOf(playlists.size + smartPlaylists.size, liked.size, downloads.size, onDevice.size),
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                Icon(Icons.Rounded.Search, "Search your library", tint = scheme.onSurfaceVariant)
            }
            if (open == null) {
                IconButton(onClick = onSettingsClick) {
                    Icon(Icons.Rounded.Settings, "Settings", tint = scheme.onSurfaceVariant)
                }
            }
        }
        AnimatedVisibility(searching) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(if (open == null) "Playlists and songs" else "Search " + open.label.lowercase()) },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            )
        }

        val q = query.trim().lowercase()
        fun List<Song>.matching() = filter { q.isEmpty() || q in it.title.lowercase() || q in it.artist.lowercase() }

        AnimatedContent(
            targetState = open?.tab ?: LIBRARY_HOME,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                val deeper = targetState != LIBRARY_HOME
                (slideInHorizontally(tween(Motion.Page)) { if (deeper) it / 6 else -it / 6 } + fadeIn(tween(Motion.Page)))
                    .togetherWith(fadeOut(tween(Motion.Press)))
            },
            label = "library",
        ) { tab ->
            val tile = tiles.firstOrNull { it.tab == tab }
            if (tile == null) {
                LibraryHome(
                    tiles = tiles,
                    playlists = playlists,
                    smartPlaylists = smartPlaylists,
                    query = query,
                    matches = if (q.isEmpty()) emptyList() else (liked + downloads + recentlyPlayed + mostPlayed + onDevice).distinctBy { it.id }.matching().take(50),
                    nowPlayingId = nowPlayingId,
                    sort = sort,
                    onSort = { sort = it },
                    asGrid = asGrid,
                    onToggleGrid = { asGrid = !asGrid },
                    onOpenTile = { query = ""; searching = false; onTabChange(it) },
                    onPlayTile = { onPlayAll(it, false) },
                    onOpenPlaylist = onOpenPlaylist,
                    onOpenSmart = onOpenSmartPlaylist,
                    onNewPlaylist = { naming = true },
                    onNewSmart = { makingSmart = true },
                    onImport = onImport,
                    onSongClick = onSongClick,
                    onSongMore = onSongMore,
                    contentPadding = contentPadding,
                )
            } else {
                CollectionPage(
                    tile = tile,
                    songs = tile.songs.matching(),
                    nowPlayingId = nowPlayingId,
                    onSongClick = onSongClick,
                    onSongMore = onSongMore,
                    onPlayAll = onPlayAll,
                    onAddFromPhone = onAddFromPhone,
                    onBrowse = onBrowse,
                    order = orderOf(tile.tab),
                    onOrder = { onOrder(tile.tab, it) },
                    contentPadding = contentPadding,
                )
            }
        }
    }
}

/** One collection: its covers, Play and Shuffle, then the songs. */
@Composable
private fun CollectionPage(
    tile: LibraryTile,
    songs: List<Song>,
    nowPlayingId: String?,
    onSongClick: (Song) -> Unit,
    onSongMore: (Song) -> Unit,
    onPlayAll: (List<Song>, Boolean) -> Unit,
    onAddFromPhone: () -> Unit,
    onBrowse: () -> Unit,
    order: com.mero.data.SongOrder?,
    onOrder: (com.mero.data.SongOrder) -> Unit,
    contentPadding: PaddingValues,
) {
    val scheme = MaterialTheme.colorScheme
    if (tile.songs.isEmpty()) {
        if (tile.tab == "On this phone") {
            EmptyTab("Music already on your phone plays here too:" + NL + "MP3s, FLAC, anything Android can open.", "Add music from this phone", onAddFromPhone)
        } else {
            EmptyTab(
                when (tile.tab) {
                    "Recent" -> "Nothing played yet."
                    "Most played" -> "Play a few things and your favourites collect here."
                    "Downloads" -> "Nothing downloaded yet." + NL + "Use the menu on a track to keep it offline."
                    else -> "No liked songs yet." + NL + "Tap the heart on a track to save it here."
                },
                "Find something to play",
                onBrowse,
            )
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 16.dp)) {
        item(key = "head") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Collage(collageCovers(tile.songs), tile.icon)
                Text(songCount(songs.size), Modifier.padding(top = 10.dp), fontSize = 13.sp, color = scheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { onPlayAll(songs, false) }, modifier = Modifier.weight(1f), enabled = songs.isNotEmpty()) {
                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Play")
                    }
                    FilledTonalButton(onClick = { onPlayAll(songs, true) }, modifier = Modifier.weight(1f), enabled = songs.isNotEmpty()) {
                        Icon(Icons.Rounded.Shuffle, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Shuffle")
                    }
                }
                if (tile.tab == "On this phone") {
                    TextButton(onClick = onAddFromPhone) { Text("Add more from this phone") }
                }
            }
        }
        if (order != null && songs.size > 1) {
            item(key = "sort") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                    com.mero.ui.components.SortButton(order, onOrder)
                }
            }
        }
        if (songs.isEmpty()) {
            item(key = "none") { Text("No songs match.", Modifier.padding(16.dp), color = scheme.onSurfaceVariant) }
        }
        items(songs, key = { it.id }) { song ->
            SongRow(song = song, highlighted = song.id == nowPlayingId, onClick = { onSongClick(song) }, onMore = { onSongMore(song) }, modifier = Modifier.animateItem())
        }
    }
}

/** A 2×2 of the first four covers (or one, or the collection's icon). */
@Composable
private fun Collage(covers: List<String>, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.size(184.dp).clip(RoundedCornerShape(24.dp)).background(scheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        when {
            covers.size >= 4 -> Column {
                covers.take(4).chunked(2).forEach { pair -> Row { pair.forEach { Artwork(it, 92, radius = 0) } } }
            }
            covers.isNotEmpty() -> Artwork(covers.first(), 184, radius = 0)
            else -> Icon(icon, null, Modifier.size(64.dp), tint = scheme.onPrimaryContainer)
        }
    }
}

private const val NL = "\n"

/** One line describing what the library holds, for the header. */
internal fun summaryOf(playlists: Int, liked: Int, downloads: Int, onDevice: Int = 0): String {
    val parts = buildList {
        if (playlists > 0) add(playlists.toString() + if (playlists == 1) " playlist" else " playlists")
        if (liked > 0) add("$liked liked")
        if (downloads > 0) add("$downloads downloaded")
        if (onDevice > 0) add("$onDevice from this phone")
    }
    return if (parts.isEmpty()) "Nothing saved yet" else parts.joinToString(" · ")
}

@Composable
private fun EmptyTab(message: String, actionLabel: String, onAction: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                message,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(16.dp))
            FilledTonalButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
private fun NewPlaylistDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New playlist") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Name") },
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
