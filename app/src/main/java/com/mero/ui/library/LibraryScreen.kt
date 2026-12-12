package com.mero.ui.library

import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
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
import com.mero.ui.components.MeroChip
import com.mero.ui.components.SongRow

val LIBRARY_TABS = listOf("Playlists", "Liked", "Downloads", "Recent", "Most played", "On this phone")

/** What a tab's chip says: the first page is the whole library at a glance, not only playlists. */
private fun chipLabel(tab: String) = if (tab == "Playlists") "All" else tab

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
    onCreateSmartPlaylist: (String, String, Int, String) -> Unit,
    onSongMore: (Song) -> Unit,
    nowPlayingId: String?,
    onSongClick: (Song) -> Unit,
    onSettingsClick: () -> Unit,
    onBrowse: () -> Unit,
    /** Play a whole tab's songs from the top, or shuffled. */
    onPlayAll: (List<Song>, Boolean) -> Unit = { _, _ -> },
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    fun songsOf(tab: String) = when (tab) {
        "Recent" -> recentlyPlayed
        "Most played" -> mostPlayed
        "Downloads" -> downloads
        "On this phone" -> onDevice
        else -> liked
    }
    // Swiping left and right moves between the tabs; the chips and the pages follow each other.
    val pager = rememberPagerState(initialPage = LIBRARY_TABS.indexOf(selectedTab).coerceAtLeast(0)) { LIBRARY_TABS.size }
    val chips = rememberLazyListState()
    LaunchedEffect(selectedTab) {
        val i = LIBRARY_TABS.indexOf(selectedTab)
        if (i >= 0 && i != pager.currentPage) pager.animateScrollToPage(i)
        if (i >= 0) chips.animateScrollToItem(i)
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { onTabChange(LIBRARY_TABS[it]) }
    }

    // Back on a collection returns to the overview first, one step at a time.
    androidx.activity.compose.BackHandler(enabled = selectedTab != LIBRARY_TABS.first()) { onTabChange(LIBRARY_TABS.first()) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(PlaylistSort.Recent) }
    var makingSmart by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize()) {
        var naming by remember { mutableStateOf(false) }
        if (makingSmart) {
            com.mero.ui.playlist.SmartPlaylistDialog(
                onDismiss = { makingSmart = false },
                onConfirm = { name, rule, min, artist -> makingSmart = false; onCreateSmartPlaylist(name, rule, min, artist) },
            )
        }
        if (naming) {
            NewPlaylistDialog(
                onDismiss = { naming = false },
                onConfirm = { naming = false; onCreatePlaylist(it) },
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .height(72.dp)
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Library", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                // What is actually in here, so the screen says something before
                // a tab is chosen.
                Text(
                    summaryOf(playlists.size + smartPlaylists.size, liked.size, downloads.size, onDevice.size),
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Reachable from every tab, not only from inside Playlists: making
            // a playlist is the thing people come to this screen to do.
            IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                Icon(androidx.compose.material.icons.Icons.Rounded.Search, "Search your library", tint = scheme.onSurfaceVariant)
            }
            IconButton(onClick = { naming = true }) {
                Icon(Icons.Rounded.PlaylistAdd, "New playlist", tint = scheme.primary)
            }
            IconButton(onClick = onSettingsClick) {
                Icon(Icons.Rounded.Settings, "Settings", tint = scheme.onSurfaceVariant)
            }
        }

        if (searching) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search your playlists and songs") },
                singleLine = true,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            )
        }
        LazyRow(
            state = chips,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(LIBRARY_TABS, key = { it }) { tab ->
                MeroChip(chipLabel(tab), tab == selectedTab, onClick = { onTabChange(tab) })
            }
        }

        HorizontalPager(pager, Modifier.weight(1f), key = { LIBRARY_TABS[it] }) { page ->
            val tab = LIBRARY_TABS[page]
            val q = query.trim().lowercase()
            val songs = songsOf(tab).filter { q.isEmpty() || q in it.title.lowercase() || q in it.artist.lowercase() }
            if (tab == "Playlists") {
                LibraryOverview(
                    tiles = libraryTiles(liked, downloads, recentlyPlayed, mostPlayed, onDevice),
                    playlists = playlists,
                    smartPlaylists = smartPlaylists,
                    query = query,
                    sort = sort,
                    onSort = { sort = it },
                    onOpenTile = onTabChange,
                    onOpenPlaylist = onOpenPlaylist,
                    onOpenSmart = onOpenSmartPlaylist,
                    onNewPlaylist = { naming = true },
                    onNewSmart = { makingSmart = true },
                    contentPadding = contentPadding,
                )
            } else if (songs.isEmpty()) {
                // An empty tab used to be a sentence alone in the middle of
                // nothing. It now says what would fill it and offers the way there.
                if (tab == "On this phone") {
                    EmptyTab(
                        message = "Music already on your phone plays here too —" + NL +
                            "MP3s, FLAC, anything Android can open.",
                        actionLabel = "Add music from this phone",
                        onAction = onAddFromPhone,
                    )
                } else {
                    EmptyTab(
                        message = when (tab) {
                            "Recent" -> "Nothing played yet."
                            "Most played" -> "Play a few things and your favourites collect here."
                            "Downloads" -> "Nothing downloaded yet." + NL +
                                "Use the menu on a track to keep it offline."
                            else -> "No liked songs yet." + NL +
                                "Tap the heart on a track to save it here."
                        },
                        actionLabel = "Find something to play",
                        onAction = onBrowse,
                    )
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                ) {
                    item(key = "play-all") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                if (songs.size == 1) "1 song" else "${songs.size} songs",
                                color = scheme.onSurfaceVariant,
                                fontSize = 14.sp,
                                modifier = Modifier.weight(1f),
                            )
                            FilledTonalButton(onClick = { onPlayAll(songs, true) }) { Text("Shuffle") }
                            androidx.compose.material3.Button(onClick = { onPlayAll(songs, false) }) { Text("Play") }
                        }
                    }
                    if (tab == "On this phone") {
                        item(key = "add-from-phone") {
                            TextButton(
                                onClick = onAddFromPhone,
                                modifier = Modifier.padding(start = 8.dp),
                            ) { Text("+ Add more from this phone") }
                        }
                    }
                    items(songs, key = { it.id }) { song ->
                        SongRow(
                            song = song,
                            highlighted = song.id == nowPlayingId,
                            onClick = { onSongClick(song) },
                            onMore = { onSongMore(song) },
                        )
                    }
                }
            }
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
