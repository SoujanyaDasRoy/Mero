package com.mero.ui.library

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.data.db.PlaylistSummary
import com.mero.data.db.SmartPlaylistSummary
import com.mero.domain.Song
import com.mero.ui.components.Artwork
import com.mero.ui.components.MeroChip
import com.mero.ui.components.clickableScaled

/** One of the collections pinned at the top of the Library: Liked, Downloads, Recent… */
data class LibraryTile(val tab: String, val label: String, val songs: List<Song>, val icon: ImageVector)

/** How the playlists in the Library are ordered. */
enum class PlaylistSort(val label: String) { Recent("Recent"), Name("A–Z"), Size("Most songs") }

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

/**
 * The Library's first page: what you have at a glance. Collections as tiles (each opens its song list),
 * then every playlist in one list you can sort. Making a playlist is a button, not a row that looks like one.
 */
@Composable
fun LibraryOverview(
    tiles: List<LibraryTile>,
    playlists: List<PlaylistSummary>,
    smartPlaylists: List<SmartPlaylistSummary>,
    query: String,
    sort: PlaylistSort,
    onSort: (PlaylistSort) -> Unit,
    onOpenTile: (String) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenSmart: (String) -> Unit,
    onNewPlaylist: () -> Unit,
    onNewSmart: () -> Unit,
    contentPadding: PaddingValues,
) {
    val scheme = MaterialTheme.colorScheme
    val ordered = orderPlaylists(playlists, smartPlaylists, sort, query)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 16.dp),
    ) {
        if (query.isBlank()) {
            item(key = "tiles") {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    tiles.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { tile -> Tile(tile, Modifier.weight(1f)) { onOpenTile(tile.tab) } }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        item(key = "playlists-head") {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Playlists", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                FilledTonalButton(onClick = onNewPlaylist, contentPadding = PaddingValues(horizontal = 14.dp)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New")
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = onNewSmart, contentPadding = PaddingValues(horizontal = 14.dp)) {
                    Icon(Icons.Rounded.Shuffle, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Smart")
                }
            }
        }
        item(key = "sort") {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaylistSort.entries.forEach { s -> MeroChip(s.label, s == sort, onClick = { onSort(s) }) }
            }
        }
        if (ordered.isEmpty()) {
            item(key = "empty") {
                Text(
                    if (query.isBlank()) "No playlists yet. Tap New to make one, then add songs from any song's menu."
                    else "No playlist matches \"$query\".",
                    Modifier.padding(24.dp),
                    color = scheme.onSurfaceVariant,
                )
            }
        }
        items(ordered, key = { if (it is PlaylistSummary) "p" + it.id else "s" + (it as SmartPlaylistSummary).id }) { item ->
            if (item is PlaylistSummary) {
                PlaylistRow(
                    art = item.displayArtwork,
                    icon = if (item.groupCode != null) Icons.Rounded.Group else Icons.AutoMirrored.Rounded.QueueMusic,
                    name = item.name,
                    sub = (if (item.groupCode != null) "Group · " else "Playlist · ") + songs(item.trackCount),
                ) { onOpenPlaylist(item.id) }
            } else {
                val smart = item as SmartPlaylistSummary
                PlaylistRow(art = null, icon = Icons.Rounded.Shuffle, name = smart.name, sub = "Smart · " + songs(smart.trackCount)) {
                    onOpenSmart(smart.id)
                }
            }
        }
    }
}

private fun songs(n: Int) = if (n == 1) "1 song" else "$n songs"

@Composable
private fun Tile(tile: LibraryTile, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .height(64.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.surfaceContainerHigh)
            .clickableScaled(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val art = tile.songs.firstOrNull { it.thumbnailUrl != null }?.thumbnailUrl
        if (art != null) {
            Artwork(art, 64, radius = 0)
        } else {
            Box(Modifier.size(64.dp).background(scheme.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(tile.icon, null, tint = scheme.onPrimaryContainer)
            }
        }
        Column(Modifier.padding(horizontal = 12.dp).weight(1f)) {
            Text(tile.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(songs(tile.songs.size), fontSize = 12.sp, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PlaylistRow(art: String?, icon: ImageVector, name: String, sub: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(72.dp).clickableScaled(onClick = onClick).padding(horizontal = 16.dp),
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

/** The tiles in their fixed order; "On this phone" only once something has been added. */
fun libraryTiles(liked: List<Song>, downloads: List<Song>, recent: List<Song>, most: List<Song>, onDevice: List<Song>): List<LibraryTile> =
    listOfNotNull(
        LibraryTile("Liked", "Liked songs", liked, Icons.Rounded.Favorite),
        LibraryTile("Downloads", "Downloads", downloads, Icons.Rounded.DownloadDone),
        LibraryTile("Recent", "Recent", recent, Icons.Rounded.History),
        LibraryTile("Most played", "Most played", most, Icons.Rounded.TrendingUp),
        LibraryTile("On this phone", "On phone", onDevice, Icons.Rounded.PhoneAndroid).takeIf { onDevice.isNotEmpty() },
    )
