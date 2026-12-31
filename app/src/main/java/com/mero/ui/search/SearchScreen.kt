package com.mero.ui.search

import androidx.compose.foundation.background
import com.mero.ui.components.pane
import com.mero.ui.components.clickableScaled
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.mero.domain.SearchResultType
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.lazy.LazyRow
import com.mero.data.atArtworkSize
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.domain.SearchItem
import com.mero.domain.Song
import com.mero.ui.components.Artwork
import com.mero.ui.components.MeroChip
import com.mero.ui.components.SongRow

/** Search opened to put songs in the queue friends share: whose it is, and what was added so far. */
class Adding(val who: com.mero.data.friends.Person?, val added: Set<String>, val onAdd: (Song) -> Unit, val onDone: () -> Unit)

@Composable
private fun AddingBar(adding: Adding, onDone: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(scheme.primaryContainer).padding(start = if (adding.who != null) 10.dp else 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (adding.who != null) com.mero.ui.friends.Avatar(adding.who.name, adding.who.id, 28)
        Text(
            "Adding to ${adding.who?.let { it.name + "'s" } ?: "your"} queue", Modifier.weight(1f),
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = scheme.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Button(onClick = onDone) { Text("Done") }
    }
}

/** At the end of a song's row while adding: add it, or that it is in. */
@Composable
private fun AddButton(song: Song, adding: Adding) {
    val scheme = MaterialTheme.colorScheme
    if (song.id in adding.added) {
        Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = scheme.primary)
            Text("Added", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = scheme.primary)
        }
    } else {
        IconButton(onClick = { adding.onAdd(song) }) { Icon(Icons.Rounded.AddCircleOutline, "Add ${song.title} to the queue", tint = scheme.primary) }
    }
}

private val SEARCH_TABS = listOf("Songs", "Albums", "Artists", "Playlists", "Podcasts")

@Composable
fun SearchScreen(
    genres: List<GenreCardData>,
    onGenreClick: (String) -> Unit,
    suggestedArtists: List<SearchItem>,
    recentlyPlayed: List<Song>,
    onSongClick: (Song) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    selectedTab: String,
    onTabChange: (String) -> Unit,
    results: List<SearchItem>,
    isSearching: Boolean,
    isLoadingMore: Boolean,
    hasMoreResults: Boolean,
    onLoadMore: () -> Unit,
    nowPlayingId: String?,
    onResultClick: (SearchItem) -> Unit,
    onSongMore: (Song) -> Unit,
    contentPadding: PaddingValues,
    /** Songs, albums, artists and shows opened from search, most recent first. */
    recentResults: List<SearchItem>,
    onClearRecent: () -> Unit,
    suggestions: List<String>,
    onPodcastCategory: (String) -> Unit,
    /** Covers for the podcast tiles, by category name. */
    podcastArt: Map<String, String?> = emptyMap(),
    /** A tile came on screen: find its cover (a genre name, or [PODCAST_KEY] + category). */
    onNeedArt: (String) -> Unit = {},
    error: String?,
    onRetry: () -> Unit,
    /** Opens speech-to-text; null when the phone has no speech recogniser. */
    onVoice: (() -> Unit)? = null,
    /** Songs tapped go into the shared queue instead of playing. */
    adding: Adding? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Tapping into the empty box is "I want to find something": that is when
    // what was found before is most useful. Back leaves the box rather than
    // the screen.
    var searchFocused by remember { mutableStateOf(false) }
    BackHandler(enabled = searchFocused && query.isEmpty()) { focusManager.clearFocus() }

    Column(modifier.fillMaxSize()) {
        Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(scheme.surfaceContainerHigh.pane())
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                )
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            "Songs, artists, lyrics, podcasts",
                            fontSize = 16.sp,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = scheme.onSurface, fontSize = 16.sp),
                        cursorBrush = SolidColor(scheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            focusManager.clearFocus()
                            onSearch()
                        }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { searchFocused = it.isFocused },
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Clear",
                            tint = scheme.onSurfaceVariant,
                        )
                    }
                } else if (onVoice != null) {
                    // Say a song, an artist or a line of the lyrics; the words
                    // go into the same search as typing them would.
                    IconButton(onClick = onVoice, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Icons.Rounded.Mic,
                            contentDescription = "Search by voice",
                            tint = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        adding?.let { AddingBar(it) { keyboard?.hide(); focusManager.clearFocus(); it.onDone() } }
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            if (isSearching) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = scheme.primary,
                    trackColor = scheme.surfaceContainerHigh,
                )
            }
        }

        if (query.isBlank() && searchFocused && recentResults.isNotEmpty()) {
            RecentResultsList(
                items = recentResults,
                nowPlayingId = nowPlayingId,
                onClick = { item ->
                    keyboard?.hide()
                    focusManager.clearFocus()
                    val song = item.song
                    if (adding != null && song != null) adding.onAdd(song) else onResultClick(item)
                },
                adding = adding,
                onSongMore = onSongMore,
                onClear = onClearRecent,
                contentPadding = contentPadding,
            )
        } else if (query.isBlank()) {
            IdleSuggestions(
                artists = suggestedArtists,
                recentlyPlayed = recentlyPlayed,
                genres = genres,
                onArtistClick = onResultClick,
                onSongClick = { song -> if (adding != null) adding.onAdd(song) else onSongClick(song) },
                onGenreClick = onGenreClick,
                contentPadding = contentPadding,
                onPodcastCategory = onPodcastCategory,
                podcastArt = podcastArt,
                onNeedArt = onNeedArt,
            )
        } else {
            // Fixed tabs across the full width with equal gaps: each pill is as
            // wide as its label, and the space left over is split evenly
            // between them. Equal-width slots were tried and cut "Playlists"
            // to "Playlis…" while "Songs" sat in half-empty space; slots sized
            // by character count cut the short ones instead.
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SEARCH_TABS.forEach { tab ->
                    MeroChip(
                        label = tab,
                        selected = tab == selectedTab,
                        onClick = { onTabChange(tab) },
                    )
                }
            }

            // What YouTube would complete this to. One tap replaces the query,
            // which is faster than finishing a long artist name on a phone
            // keyboard and fixes the spelling while it is at it.
            if (suggestions.isNotEmpty() && selectedTab != "Podcasts") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    suggestions.forEach { suggestion ->
                        SuggestionPill(suggestion) { onQueryChange(suggestion) }
                    }
                }
            }

            if (error != null && results.isEmpty() && !isSearching) {
                SearchFailed(error, onRetry)
            } else {
                val listState = rememberLazyListState()

                val shouldLoadMore = remember {
                    derivedStateOf {
                        val totalItems = listState.layoutInfo.totalItemsCount
                        val lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                        totalItems > 0 && lastVisibleIndex >= totalItems - 4
                    }
                }

                // Keyed on the result count too: a page that adds a few rows can
                // leave "near the end" true, and keyed on that alone nothing
                // would ever ask for the next page.
                LaunchedEffect(shouldLoadMore.value, results.size, hasMoreResults, isLoadingMore) {
                    if (shouldLoadMore.value && hasMoreResults && !isLoadingMore && !isSearching) {
                        onLoadMore()
                    }
                }

                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 80.dp),
                ) {
                    items(results, key = { it.id }) { result ->
                        val rowSong = result.song ?: Song(
                            id = result.id,
                            title = result.title,
                            artist = result.subtitle,
                            thumbnailUrl = result.thumbnailUrl,
                        )
                        SongRow(
                            song = rowSong,
                            subtitle = result.subtitle,
                            // null == null would light up every album and podcast
                            // while nothing is playing.
                            highlighted = nowPlayingId != null && result.song?.id == nowPlayingId,
                            onClick = {
                                // Picking a result is the end of typing. Without
                                // this the track started but the keyboard stayed
                                // up, covering half the screen and needing a back
                                // press of its own to dismiss.
                                // Both: clearing focus alone leaves the IME up on
                                // some keyboards, and hiding alone leaves the field
                                // focused so the next tap re-opens it.
                                val song = result.song
                                if (adding != null && song != null) {
                                    adding.onAdd(song)
                                } else {
                                keyboard?.hide()
                                focusManager.clearFocus()
                                onResultClick(result)
                                }
                            },
                            onMore = result.song?.let { { onSongMore(it) } },
                            trailing = result.song?.let { song -> adding?.let { { AddButton(song, it) } } },
                        )
                    }

                    if (isLoadingMore) {
                        item(key = "loading-more") {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(28.dp),
                                    color = scheme.primary,
                                    strokeWidth = 2.5.dp,
                                )
                            }
                        }
                    }
            }
            }
        }
    }
}

/** A genre tile: the name, and a cover from that shelf once one has loaded. */
data class GenreCardData(val title: String, val artworkUrl: String?)

/** Prefix of a podcast category's tile key, so it never collides with a genre of the same name. */
const val PODCAST_KEY = "pod:"

/**
 * A tile with a real cover behind its name: a picture of what it sounds like says more than a flat
 * colour. The colour is only what shows while the cover is on its way (or if there is none).
 */
@Composable
private fun ArtTile(
    title: String,
    artworkUrl: String?,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(genreTint(title))
            .clickableScaled(onClick = onClick),
    ) {
        AsyncImage(
            model = artworkUrl?.atArtworkSize(400),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
        )
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.78f)),
            ),
        )
        Text(
            title,
            Modifier.align(Alignment.BottomStart).padding(12.dp),
            color = Color.White,
            fontSize = 15.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A stable colour per genre, for the moment before its cover arrives. Derived from the name so a
 * tile keeps it between sessions, and dark enough for white text.
 */
private fun genreTint(title: String): Color {
    val palette = listOf(
        Color(0xFF1E3264), Color(0xFF8D67AB), Color(0xFFE8115B), Color(0xFF148A08),
        Color(0xFFB95700), Color(0xFF503750), Color(0xFF477D95), Color(0xFF7358FF),
        Color(0xFFAF2896), Color(0xFF0D73EC), Color(0xFFDC148C), Color(0xFF056952),
    )
    val index = ((title.hashCode() % palette.size) + palette.size) % palette.size
    return palette[index]
}

/** How many Browse tiles show before "Show all": enough to choose from, not a wall to scroll. */
private const val BROWSE_PREVIEW = 8

/**
 * What the search screen shows before anything has been typed. Theirs first (the artists and songs
 * already on the phone), then genres with their own covers, then podcasts in one swipeable row.
 *
 * One grid, with the rows as full-width items inside it, not a LazyColumn wrapped around a grid,
 * which measures the grid against an infinite height and crashes.
 */
@Composable
private fun IdleSuggestions(
    artists: List<SearchItem>,
    recentlyPlayed: List<Song>,
    genres: List<GenreCardData>,
    podcastArt: Map<String, String?>,
    onNeedArt: (String) -> Unit,
    onArtistClick: (SearchItem) -> Unit,
    onSongClick: (Song) -> Unit,
    onGenreClick: (String) -> Unit,
    contentPadding: PaddingValues,
    onPodcastCategory: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var allGenres by rememberSaveable { mutableStateOf(false) }
    val shown = if (allGenres) genres else genres.take(BROWSE_PREVIEW)
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            bottom = contentPadding.calculateBottomPadding() + 80.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (artists.isNotEmpty()) {
            item(key = "artists-heading", span = { GridItemSpan(maxLineSpan) }) {
                IdleHeading(if (recentlyPlayed.isEmpty()) "Artists" else "Artists you play")
            }
            item(key = "artists", span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    artists.forEach { artist ->
                        Column(
                            Modifier
                                .width(96.dp)
                                .clickableScaled { onArtistClick(artist) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            // Circular, the way every music app draws a person
                            // rather than a record.
                            Artwork(artist.thumbnailUrl, size = 96, radius = 48)
                            Text(
                                artist.title,
                                Modifier.padding(top = 8.dp),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (recentlyPlayed.isNotEmpty()) {
            item(key = "recent-heading", span = { GridItemSpan(maxLineSpan) }) {
                IdleHeading("Pick up where you left off")
            }
            item(key = "recent", span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    recentlyPlayed.take(10).forEach { song ->
                        Column(
                            Modifier
                                .width(124.dp)
                                .clickableScaled { onSongClick(song) },
                        ) {
                            Artwork(song.thumbnailUrl, size = 124, radius = 14)
                            Text(
                                song.title,
                                Modifier.padding(top = 8.dp),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                song.artist,
                                fontSize = 11.sp,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        item(key = "browse-heading", span = { GridItemSpan(maxLineSpan) }) {
            IdleHeading("Browse")
        }
        items(shown, key = { it.title }) { genre ->
            LaunchedEffect(genre.title) { onNeedArt(genre.title) }
            ArtTile(genre.title, genre.artworkUrl, Modifier.fillMaxWidth().aspectRatio(1.6f)) { onGenreClick(genre.title) }
        }
        if (genres.size > BROWSE_PREVIEW) {
            item(key = "browse-more", span = { GridItemSpan(maxLineSpan) }) {
                TextButton(onClick = { allGenres = !allGenres }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (allGenres) "Show fewer" else "Show all ${genres.size}")
                }
            }
        }

        item(key = "podcasts-heading", span = { GridItemSpan(maxLineSpan) }) {
            IdleHeading("Podcasts")
        }
        item(key = "podcasts", span = { GridItemSpan(maxLineSpan) }) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(PODCAST_CATEGORIES, key = { it }) { category ->
                    LaunchedEffect(category) { onNeedArt(PODCAST_KEY + category) }
                    ArtTile(category, podcastArt[category], Modifier.size(132.dp)) { onPodcastCategory(category) }
                }
            }
        }
    }
}

@Composable
private fun IdleHeading(text: String) {
    Text(
        text,
        Modifier.padding(top = 16.dp, bottom = 10.dp),
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun SuggestionPill(label: String, leading: ImageVector = Icons.Rounded.Search, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(scheme.surfaceContainerHigh.pane())
            .clickableScaled(onClick = onClick)
            .padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(leading, null, Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
        Text(label, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Spec §9: a failed search says so and offers the retry, never a blank list. */
@Composable
private fun SearchFailed(message: String, onRetry: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.CloudOff, null, Modifier.size(40.dp), tint = scheme.onSurfaceVariant)
        Text(
            "Search didn't go through",
            Modifier.padding(top = 12.dp),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            message,
            Modifier.padding(top = 6.dp),
            fontSize = 13.sp,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Button(onClick = onRetry, Modifier.padding(top = 16.dp)) { Text("Try again") }
    }
}

/**
 * What was opened from search before, shown as the things themselves — cover,
 * title, artist — rather than the words typed to find them. A song plays
 * again with one tap; an album, artist or show opens.
 */
@Composable
private fun RecentResultsList(
    items: List<SearchItem>,
    nowPlayingId: String?,
    onClick: (SearchItem) -> Unit,
    onSongMore: (Song) -> Unit,
    onClear: () -> Unit,
    contentPadding: PaddingValues,
    adding: Adding?,
) {
    LazyColumn(contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 80.dp)) {
        item(key = "recent-heading") {
            Row(
                Modifier.fillMaxWidth().padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { IdleHeading("Recent searches") }
                TextButton(onClick = onClear) { Text("Clear") }
            }
        }
        items(items, key = { "recent-" + it.id }) { item ->
            SongRow(
                song = item.song ?: Song(id = item.id, title = item.title, artist = item.subtitle, thumbnailUrl = item.thumbnailUrl),
                subtitle = when (item.type) {
                    SearchResultType.Song -> item.subtitle
                    SearchResultType.Album -> "Album · " + item.subtitle
                    SearchResultType.Artist -> "Artist"
                    SearchResultType.Playlist -> "Playlist · " + item.subtitle
                    SearchResultType.Podcast -> "Podcast · " + item.subtitle
                },
                highlighted = nowPlayingId != null && item.song?.id == nowPlayingId,
                onClick = { onClick(item) },
                onMore = item.song?.let { song -> { onSongMore(song) } },
                trailing = item.song?.let { song -> adding?.let { { AddButton(song, it) } } },
            )
        }
    }
}
