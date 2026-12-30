package com.mero.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.mero.ui.components.pane
import com.mero.data.atArtworkSize
import com.mero.data.db.PlaylistSummary
import com.mero.data.db.SmartPlaylistSummary
import com.mero.domain.Song
import com.mero.ui.components.Artwork
import com.mero.ui.components.SongRow
import com.mero.ui.components.clickableScaled
import com.mero.ui.components.reveal

/** One of the collections on the Library's home: Liked, Downloads, Recent… Each opens its own page. */
data class LibraryTile(val tab: String, val label: String, val songs: List<Song>, val icon: ImageVector)

/** How the playlists in the Library are ordered. */
enum class PlaylistSort(val label: String) { Recent("Recently added"), Name("Name (A–Z)"), Size("Most songs") }

/** Playlists and smart playlists as one list in the chosen order, filtered by [query] (case-insensitive). */
internal fun orderPlaylists(
    playlists: List<PlaylistSummary>,
    smart: List<SmartPlaylistSummary>,
    sort: PlaylistSort,
    query: String,
): List<Any> {
    val q = query.trim().lowercase()
    val p = playlists.filter { q.isEmpty() || q in it.name.lowercase() }
    val s = smart.filter { q.isEmpty() || q in it.name.lowercase() }
    return when (sort) {
        PlaylistSort.Recent -> p.sortedByDescending { it.createdAt } + s
        PlaylistSort.Name -> (p + s).sortedBy { (if (it is PlaylistSummary) it.name else (it as SmartPlaylistSummary).name).lowercase() }
        PlaylistSort.Size -> (p + s).sortedByDescending { if (it is PlaylistSummary) it.trackCount else (it as SmartPlaylistSummary).trackCount }
    }
}

/** The collections in their order. Liked is drawn as the big card; the rest as small tiles. */
fun libraryTiles(liked: List<Song>, downloads: List<Song>, recent: List<Song>, most: List<Song>, onDevice: List<Song>): List<LibraryTile> =
    listOf(
        LibraryTile("Liked", "Liked songs", liked, Icons.Rounded.Favorite),
        LibraryTile("Downloads", "Downloads", downloads, Icons.Rounded.DownloadDone),
        LibraryTile("Recent", "Recent", recent, Icons.Rounded.History),
        LibraryTile("Most played", "Most played", most, Icons.Rounded.TrendingUp),
        LibraryTile("On this phone", "On phone", onDevice, Icons.Rounded.PhoneAndroid),
    )

internal fun songCount(n: Int) = if (n == 1) "1 song" else "$n songs"

/** Covers for a collage: the first four different ones. */
internal fun collageCovers(songs: List<Song>): List<String> = songs.mapNotNull { it.thumbnailUrl }.distinct().take(4)

/**
 * The Library's home: Liked songs as a hero with a play button, the other collections as tiles, then
 * your playlists as covers (or a list) with sorting. Search also lists matching songs.
 */
@Composable
fun LibraryHome(
    tiles: List<LibraryTile>,
    playlists: List<PlaylistSummary>,
    smartPlaylists: List<SmartPlaylistSummary>,
    query: String,
    matches: List<Song>,
    nowPlayingId: String?,
    sort: PlaylistSort,
    onSort: (PlaylistSort) -> Unit,
    asGrid: Boolean,
    onToggleGrid: () -> Unit,
    onOpenTile: (String) -> Unit,
    onPlayTile: (List<Song>) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenSmart: (String) -> Unit,
    onNewPlaylist: () -> Unit,
    onNewSmart: () -> Unit,
    onImport: () -> Unit,
    onSongClick: (Song) -> Unit,
    onSongMore: (Song) -> Unit,
    contentPadding: PaddingValues,
) {
    val scheme = MaterialTheme.colorScheme
    val ordered = orderPlaylists(playlists, smartPlaylists, sort, query)
    val liked = tiles.first()
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (query.isBlank()) {
            item(key = "liked", span = { GridItemSpan(maxLineSpan) }) {
                LikedHero(liked, Modifier.reveal("library-liked"), { onOpenTile(liked.tab) }) { onPlayTile(liked.songs) }
            }
            items(tiles.drop(1), key = { it.tab }) { tile ->
                SmallTile(tile, Modifier.reveal("library-" + tile.tab, 1)) { onOpenTile(tile.tab) }
            }
        }
        item(key = "head", span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Playlists", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                SortButton(sort, onSort)
                IconButton(onClick = onToggleGrid) {
                    Icon(
                        if (asGrid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                        if (asGrid) "Show as list" else "Show as covers",
                        tint = scheme.onSurfaceVariant,
                    )
                }
            }
        }
        item(key = "new", span = { GridItemSpan(maxLineSpan) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = onNewPlaylist, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New playlist")
                }
                FilledTonalButton(onClick = onNewSmart, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Shuffle, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Smart playlist")
                }
            }
        }
        // Bringing a playlist over from Spotify or YouTube used to live only in Settings, where nobody looks for it.
        item(key = "import", span = { GridItemSpan(maxLineSpan) }) {
            androidx.compose.material3.OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import from Spotify or YouTube")
            }
        }
        if (ordered.isEmpty()) {
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (query.isBlank()) "No playlists yet. Make one, then add songs from any song's menu."
                    else "No playlist matches \"$query\".",
                    Modifier.padding(vertical = 8.dp),
                    color = scheme.onSurfaceVariant,
                )
            }
        }
        items(
            ordered,
            key = { if (it is PlaylistSummary) "p" + it.id else "s" + (it as SmartPlaylistSummary).id },
            span = { GridItemSpan(if (asGrid) 1 else maxLineSpan) },
        ) { item ->
            val playlist = item as? PlaylistSummary
            val smart = item as? SmartPlaylistSummary
            val name = playlist?.name ?: smart!!.name
            val sub = when {
                smart != null -> "Smart · " + songCount(smart.trackCount)
                playlist!!.groupCode != null -> "Group · " + songCount(playlist.trackCount)
                else -> songCount(playlist.trackCount)
            }
            val icon = when {
                smart != null -> Icons.Rounded.Shuffle
                playlist!!.groupCode != null -> Icons.Rounded.Group
                else -> Icons.AutoMirrored.Rounded.QueueMusic
            }
            val open = { if (playlist != null) onOpenPlaylist(playlist.id) else onOpenSmart(smart!!.id) }
            if (asGrid) CoverCard(playlist?.displayArtwork, icon, name, sub, open) else PlaylistRow(playlist?.displayArtwork, icon, name, sub, open)
        }
        if (query.isNotBlank() && matches.isNotEmpty()) {
            item(key = "songs-head", span = { GridItemSpan(maxLineSpan) }) {
                Text("Songs", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
            }
            items(matches, key = { "m" + it.id }, span = { GridItemSpan(maxLineSpan) }) { song ->
                SongRow(song, onClick = { onSongClick(song) }, highlighted = song.id == nowPlayingId, onMore = { onSongMore(song) }, modifier = Modifier.animateItem())
            }
        }
    }
}

@Composable
private fun SortButton(sort: PlaylistSort, onSort: (PlaylistSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.AutoMirrored.Rounded.Sort, "Sort playlists", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            PlaylistSort.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    onClick = { open = false; onSort(option) },
                    trailingIcon = { if (option == sort) Icon(Icons.Rounded.Check, null) },
                )
            }
        }
    }
}

/** Liked songs, the biggest thing on the page: covers from them, the count, and a play button. */
@Composable
private fun LikedHero(tile: LibraryTile, modifier: Modifier, onOpen: () -> Unit, onPlay: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier
            .fillMaxWidth()
            .height(148.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(scheme.primaryContainer, scheme.secondaryContainer)))
            .clickableScaled(onClick = onOpen),
    ) {
        // Up to three covers fanned out on the right; the words keep the left.
        Row(Modifier.align(Alignment.CenterEnd).padding(end = 16.dp), horizontalArrangement = Arrangement.spacedBy((-28).dp)) {
            collageCovers(tile.songs).take(3).forEach { url -> Artwork(url, 76, radius = 14) }
        }
        if (collageCovers(tile.songs).isEmpty()) {
            // No covers to show yet: a big soft heart keeps the card from looking half empty.
            Icon(tile.icon, null, Modifier.align(Alignment.CenterEnd).padding(end = 20.dp).size(96.dp), tint = scheme.primary.copy(alpha = 0.18f))
        }
        Column(Modifier.align(Alignment.TopStart).padding(18.dp)) {
            Icon(tile.icon, null, tint = scheme.primary)
            Spacer(Modifier.height(6.dp))
            Text(tile.label, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = scheme.onPrimaryContainer)
            Text(songCount(tile.songs.size), fontSize = 13.sp, color = scheme.onPrimaryContainer.copy(alpha = 0.75f))
        }
        if (tile.songs.isNotEmpty()) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, bottom = 12.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(scheme.primary)
                    .clickableScaled(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.PlayArrow, "Play liked songs", tint = scheme.onPrimary) }
        }
    }
}

@Composable
private fun SmallTile(tile: LibraryTile, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .height(68.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(scheme.surfaceContainerHigh.pane())
            .clickableScaled(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val art = tile.songs.firstOrNull { it.thumbnailUrl != null }?.thumbnailUrl
        Box(Modifier.size(68.dp).background(scheme.primaryContainer), contentAlignment = Alignment.Center) {
            if (art != null) Artwork(art, 68, radius = 0) else Icon(tile.icon, null, tint = scheme.onPrimaryContainer)
        }
        Column(Modifier.padding(horizontal = 12.dp).weight(1f)) {
            Text(tile.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(songCount(tile.songs.size), fontSize = 12.sp, color = scheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun CoverCard(art: String?, icon: ImageVector, name: String, sub: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.clickableScaled(onClick = onClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)).background(scheme.surfaceContainerHigh.pane()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(44.dp), tint = scheme.onSurfaceVariant)
            if (art != null) AsyncImage(art.atArtworkSize(400), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
        Text(name, Modifier.padding(top = 8.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, fontSize = 12.sp, color = scheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun PlaylistRow(art: String?, icon: ImageVector, name: String, sub: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(64.dp).clickableScaled(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Artwork(art, 56, radius = 12, icon = icon)
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, fontSize = 13.sp, color = scheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
