package com.mero.ui.home

import androidx.compose.animation.AnimatedVisibility
import com.mero.ui.components.pane
import com.mero.ui.components.clickableScaled
import com.mero.ui.components.reveal
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import com.mero.ui.components.meltUnder
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.R
import com.mero.data.HomeSection
import com.mero.domain.Song
import com.mero.ui.components.Artwork
import java.util.Calendar

/** The greeting's bar, which the page scrolls under. */
private val TOP_BAR = 68.dp

/**
 * Home, with a shape instead of a stack.
 *
 * Every shelf used to be rendered identically — same card size, same heading
 * weight, one after another — so the screen had no entry point. Nothing was
 * first, nothing was yours, and the fastest way back to a song you played an
 * hour ago was to search for it again.
 *
 * Now the top of the screen is about this listener (what they were playing,
 * addressed by time of day), the first shelf is given room to be a feature,
 * and discovery continues below it endlessly as before.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    sections: List<HomeSection>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    loadingMore: Boolean,
    onSongClick: (Song, List<Song>) -> Unit,
    displayName: String,
    recentlyPlayed: List<Song>,
    /** A pull-down, on top of the feed reloading. */
    onPull: () -> Unit = {},
    contentPadding: PaddingValues,
    /** "Made for you": one mix per artist this listener loves. */
    mixes: List<com.mero.data.MixSeed> = emptyList(),
    onMix: (com.mero.data.MixSeed) -> Unit = {},
    onMood: (com.mero.data.Mood) -> Unit = {},
    /** The user's own photo icon, when they have made one (Settings > App icon). */
    customLogo: androidx.compose.ui.graphics.ImageBitmap? = null,
    /** Requests waiting for an answer: a number on the Friends button. Without any, a friend playing is a dot. */
    friendsBadge: Int = 0,
    onFriends: () -> Unit = {},
    /** Friends playing something right now: a row of their songs, so listening along is one tap from Home. */
    friendsListening: List<com.mero.data.friends.Friend> = emptyList(),
    /** The friend being followed, or asked. */
    following: com.mero.data.friends.Following? = null,
    onListenAlong: (com.mero.data.friends.Friend) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    // Each song once: what "Jump back in" shows is not repeated below it.
    val shelves = remember(sections, recentlyPlayed) {
        com.mero.data.dedupeShelves(sections, recentlyPlayed.take(6).mapTo(HashSet()) { it.id })
    }

    // The feed's own loading flag only covers an empty screen, so a pull keeps
    // its own: on until new shelves arrive, and never stuck if none do.
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(sections) { pulled = false }
    LaunchedEffect(pulled) {
        if (pulled) {
            kotlinx.coroutines.delay(10_000)
            pulled = false
        }
    }

    // Pull in the next batch of shelves before the user hits the bottom, so the
    // feed reads as continuous rather than as a page that ran out.
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            total > 0 && last >= total - 2
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { nearEnd }.collect { if (it) onLoadMore() }
    }

    val pull = rememberPullToRefreshState()
    Box(modifier.fillMaxSize()) {
        when {
            // Only when there is nothing of this listener's own to show. Moods,
            // "Jump back in" and the mixes are on the phone; hiding them behind
            // a spinner while YouTube answers made Home a blank page, and an
            // error page when offline.
            loading && sections.isEmpty() && recentlyPlayed.isEmpty() -> Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = scheme.primary) }

            error != null && sections.isEmpty() && recentlyPlayed.isEmpty() -> Box(
                Modifier
                    .fillMaxSize()
                    .clickableScaled(onClick = onRetry),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Couldn't load music.\n$error\n\nTap to retry.",
                    Modifier.padding(32.dp),
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            // Pull down for a fresh feed, the way every feed on the phone works.
            else -> PullToRefreshBox(
                modifier = Modifier.fillMaxSize(),
                isRefreshing = pulled,
                state = pull,
                indicator = {
                    PullToRefreshDefaults.Indicator(pull, pulled, Modifier.align(Alignment.TopCenter).padding(top = TOP_BAR))
                },
                onRefresh = {
                    pulled = true
                    onRetry()
                    onPull()
                },
            ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().meltUnder(TOP_BAR) {
                    if (listState.firstVisibleItemIndex > 0) 1f else (listState.firstVisibleItemScrollOffset / 120f).coerceAtMost(1f)
                },
                contentPadding = PaddingValues(top = TOP_BAR, bottom = contentPadding.calculateBottomPadding()),
            ) {
                item(key = "moods") { Box(Modifier.reveal("home-moods", 0)) { MoodPills(onMood) } }

                if (friendsListening.isNotEmpty()) {
                    item(key = "friends-listening") { FriendsListening(friendsListening, following, onFriends, onListenAlong) }
                }

                if (recentlyPlayed.isNotEmpty()) {
                    item(key = "jump-back-in") {
                        Box(Modifier.reveal("home-jump-back-in", 1)) {
                            QuickPicks(
                                songs = recentlyPlayed.take(6),
                                onSongClick = { song -> onSongClick(song, recentlyPlayed) },
                            )
                        }
                    }
                }

                if (mixes.isNotEmpty()) {
                    item(key = "made-for-you") { Box(Modifier.reveal("home-made-for-you", 2)) { MadeForYou(mixes, onMix) } }
                }

                if (sections.isEmpty() && loading) {
                    item(key = "shelves-loading") {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(28.dp), color = scheme.primary, strokeWidth = 2.dp)
                        }
                    }
                } else if (sections.isEmpty() && error != null) {
                    item(key = "shelves-error") {
                        Text(
                            "Couldn't load more music right now. Tap to try again.",
                            Modifier
                                .fillMaxWidth()
                                .clickableScaled(onClick = onRetry)
                                .padding(24.dp),
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                shelves.forEachIndexed { index, section ->
                    item(key = section.title) {
                        Box(Modifier.reveal("home-shelf-" + section.title, 3 + minOf(index, 4))) {
                            if (index == 0) {
                                FeatureShelf(section, onSongClick)
                            } else {
                                Shelf(section, onSongClick)
                            }
                        }
                    }
                }

                item {
                    if (loadingMore) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                Modifier.size(28.dp),
                                color = scheme.primary,
                                strokeWidth = 2.dp,
                            )
                        }
                    } else {
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
            }
        }

        // Last, so the list scrolls beneath it.
        Row(
            Modifier
                .fillMaxWidth()
                .height(TOP_BAR)
                // A tap here is not for the card that has scrolled beneath.
                .pointerInput(Unit) { detectTapGestures {} }
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (customLogo != null) {
                // The saved icon carries the adaptive-icon margin; scaled up,
                // this shows the part a launcher would.
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp)),
                ) {
                    Image(
                        customLogo,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().scale(1.5f),
                    )
                }
            } else {
                Image(
                    painter = painterResource(R.drawable.mero_logo),
                    contentDescription = null,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp)),
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(
                    greeting(displayName),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "What are we listening to?",
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            // No settings gear here: the bottom bar already has one, and two
            // ways into the same screen in one viewport is just noise.
            IconButton(onClick = onFriends) {
                androidx.compose.material3.BadgedBox(badge = {
                    if (friendsBadge > 0) androidx.compose.material3.Badge { Text(friendsBadge.toString()) }
                    else if (friendsListening.isNotEmpty()) androidx.compose.material3.Badge(containerColor = scheme.primary)
                }) {
                    Icon(Icons.Rounded.Group, "Friends", tint = scheme.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * The songs this person actually played, two to a row.
 *
 * A wide short tile rather than another square card: these are known
 * quantities being returned to, not things to browse, so the title matters
 * more than the artwork and the row can be half the height.
 */
/** What friends are playing now. The headphones start listening along; the rest of the card opens Friends. */
@Composable
private fun FriendsListening(
    friends: List<com.mero.data.friends.Friend>,
    following: com.mero.data.friends.Following?,
    onOpen: () -> Unit,
    onListen: (com.mero.data.friends.Friend) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column {
        ShelfTitle("Friends listening")
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(friends.size, key = { friends[it].id }) { i ->
                val f = friends[i]
                val p = f.presence ?: return@items
                Row(
                    Modifier
                        .width(260.dp)
                        .height(72.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(scheme.surfaceContainerHigh.pane())
                        .clickableScaled(onClick = onOpen),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(p.thumb, size = 72, radius = 16)
                    Column(Modifier.padding(horizontal = 12.dp).weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            com.mero.ui.friends.Avatar(f.name, f.id, 18)
                            Text(f.name, fontSize = 12.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(p.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(p.artist, fontSize = 12.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (following?.host?.id == f.id) {
                        Text(if (following.accepted) "Together" else "Asked", Modifier.padding(end = 14.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = scheme.primary)
                    } else {
                        androidx.compose.material3.FilledIconButton(onClick = { onListen(f) }, Modifier.padding(end = 10.dp)) {
                            Icon(Icons.Rounded.Headphones, "Listen along with ${f.name}")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickPicks(songs: List<Song>, onSongClick: (Song) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 4.dp)) {
        ShelfTitle("Jump back in")
        songs.chunked(2).forEach { pair ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                pair.forEach { song ->
                    Row(
                        Modifier
                            .weight(1f)
                            .height(56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(scheme.surfaceContainerHigh.pane())
                            .clickableScaled { onSongClick(song) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(song.thumbnailUrl, size = 56, radius = 14)
                        Text(
                            song.title,
                            Modifier.padding(horizontal = 10.dp),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                // Keeps a lone last item at half width instead of stretching it
                // across the row, where it would read as a different component.
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/**
 * One tap to a mood. Each starts a mix of songs for that mood, reordered for
 * this listener's taste, so "Romance" means their kind of romance.
 */
@Composable
private fun MoodPills(onMood: (com.mero.data.Mood) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .horizontalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.mero.data.Mood.entries.forEach { mood ->
            Text(
                mood.label,
                Modifier
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(scheme.surfaceContainerHigh.pane())
                    .clickableScaled { onMood(mood) }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * "Made for you": a mix per artist this listener loves. Each starts from
 * that artist's most-played song and continues with similar music, ordered
 * by the taste engine. Built from this phone's history, so it needs no
 * loading and no account.
 */
@Composable
private fun MadeForYou(mixes: List<com.mero.data.MixSeed>, onMix: (com.mero.data.MixSeed) -> Unit) {
    Column(Modifier.padding(top = 4.dp)) {
        ShelfTitle("Made for you", subtitle = "Mixes from what you love")
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            mixes.forEach { mix ->
                Box(
                    Modifier
                        .size(160.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickableScaled { onMix(mix) },
                ) {
                    Artwork(mix.seed.thumbnailUrl, size = 160, radius = 20)
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                androidx.compose.ui.graphics.Brush.verticalGradient(
                                    0.35f to androidx.compose.ui.graphics.Color.Transparent,
                                    1f to androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.8f),
                                ),
                            ),
                    )
                    Column(
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(12.dp),
                    ) {
                        // "Your Mix" is the one built from taste, not from an artist.
                        val yours = mix.artist == com.mero.data.YOUR_MIX
                        val daily = mix.dailySeeds.isNotEmpty()
                        Text(
                            if (yours) "MADE FOR YOU" else if (daily) mix.dailyArtists.joinToString(", ").uppercase() else "MIX",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f),
                        )
                        Text(
                            if (yours) "Your Mix" else mix.artist,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = androidx.compose.ui.graphics.Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** The first shelf, given the room to look like the front of the app. */
@Composable
private fun FeatureShelf(section: HomeSection, onSongClick: (Song, List<Song>) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 8.dp)) {
        ShelfTitle(section.title, subtitle = section.subtitle ?: "Fresh every time you open Mero")
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            section.songs.forEach { song ->
                Column(
                    Modifier
                        .width(196.dp)
                        .clickableScaled { onSongClick(song, section.songs) },
                ) {
                    Box {
                        Artwork(song.thumbnailUrl, size = 196, radius = 20)
                        Box(
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(10.dp)
                                .size(38.dp)
                                .clip(RoundedCornerShape(19.dp))
                                .background(scheme.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = scheme.onPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Text(
                        song.title,
                        Modifier.padding(top = 10.dp),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        song.artist,
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Every shelf after the first. */
@Composable
private fun Shelf(section: HomeSection, onSongClick: (Song, List<Song>) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column {
        ShelfTitle(section.title, subtitle = section.subtitle)
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            section.songs.forEach { song ->
                Column(
                    Modifier
                        .width(146.dp)
                        .clickableScaled { onSongClick(song, section.songs) },
                ) {
                    Artwork(song.thumbnailUrl, size = 146, radius = 18)
                    Text(
                        song.title,
                        Modifier.padding(top = 8.dp),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        song.artist,
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp)) {
        // Apple Music's section headings are the loudest thing on the
        // screen after the art. Ours were barely above body text.
        Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
        if (subtitle != null) {
            Text(
                subtitle,
                Modifier.padding(top = 2.dp),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Time-of-day greeting. Boundaries chosen for when people are awake rather
 * than by the clock's quarters: "good evening" at five, not at six, and
 * anything past ten at night is still night rather than a fresh morning.
 */
internal fun greetingFor(hour: Int): String = when (hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Still up?"
}

/**
 * The greeting with a name on it, when there is one.
 *
 * The late-night one is a question, so the name goes inside it — "Still up,
 * Ana?" rather than "Still up?, Ana". A greeting nobody has given a name to
 * stays exactly as it was.
 */
internal fun greetingFor(hour: Int, name: String): String {
    val greeting = greetingFor(hour)
    val trimmed = name.trim()
    return when {
        trimmed.isEmpty() -> greeting
        greeting.endsWith("?") -> greeting.dropLast(1) + ", " + trimmed + "?"
        else -> "$greeting, $trimmed"
    }
}

private fun greeting(name: String): String =
    greetingFor(Calendar.getInstance().get(Calendar.HOUR_OF_DAY), name)
