package com.mero.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.mero.domain.Song

/**
 * What the ⋮ next to a track opens.
 *
 * Until now that button opened the add-to-playlist screen directly, which meant
 * every other per-track action had nowhere to live — queueing, liking, starting
 * a radio from a song. This is that missing layer.
 */
@Composable
fun SongMenuSheet(
    song: Song,
    liked: Boolean,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onToggleLike: () -> Unit,
    onDownload: () -> Unit,
    downloaded: Boolean,
    onStartRadio: () -> Unit,
    onGoToArtist: () -> Unit,
    onShare: () -> Unit,
    onClose: () -> Unit,
    /** The caller holds it so that Back can play the exit too: set its target to false. */
    shown: MutableTransitionState<Boolean>,
    /** Set only when the menu was opened from inside a playlist; adds a row that takes the song out of it. */
    onRemoveFromPlaylist: (() -> Unit)? = null,
    /** Set only for a song Mero chose (autoplay, a mix): "Not interested" (spec v2). A song the person picked is theirs. */
    onNotInterested: (() -> Unit)? = null,
    onNotNow: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    HideKeyboardWhen()

    // The sheet slides up over a scrim that fades in, and goes the same way back: `close` plays the exit, and only
    // then tells the caller, which is what takes the sheet off the screen.
    val close = { shown.targetState = false }
    LaunchedEffect(shown.currentState, shown.targetState) { if (!shown.currentState && !shown.targetState) onClose() }

    // Scrim plus bottom alignment: a sheet that opens from the top of the
    // screen reads as a screen, not a menu, and leaves the list it belongs to
    // invisible behind it.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
    AnimatedVisibility(shown, enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = { close() },
                ),
        )
    }
    AnimatedVisibility(
        shown,
        enter = Motion.SheetIn,
        exit = Motion.SheetOut,
    ) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(scheme.surfaceContainer)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = {},
            )
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AsyncImage(
                model = song.thumbnailUrl,
                contentDescription = null,
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(scheme.surfaceContainerHighest),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    song.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    song.artist,
                    fontSize = 13.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Sharing is the thing people open this for most: one tap here, not the last of eight rows.
            if (song.isYouTube) {
                IconButton(onClick = { close(); onShare() }) {
                    Icon(Icons.Rounded.Share, "Share", tint = scheme.primary)
                }
            }
        }
        HorizontalDivider(color = scheme.outlineVariant)

        MenuRow(Icons.Rounded.PlaylistPlay, "Play next") { close(); onPlayNext() }
        MenuRow(Icons.Rounded.LibraryAdd, "Add to queue") { close(); onAddToQueue() }
        MenuRow(Icons.Rounded.PlaylistAdd, "Add to playlist") { close(); onAddToPlaylist() }
        onRemoveFromPlaylist?.let { remove ->
            MenuRow(Icons.Rounded.RemoveCircleOutline, "Remove from this playlist") { close(); remove() }
        }
        onNotNow?.let { later ->
            MenuRow(Icons.Rounded.Snooze, "Not now", "Stop suggesting it for 30 days") { close(); later() }
        }
        onNotInterested?.let { nope ->
            MenuRow(Icons.Rounded.ThumbDown, "Not interested", "Never suggest it") { close(); nope() }
        }
        MenuRow(
            if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            if (liked) "Remove from liked" else "Add to liked",
        ) { close(); onToggleLike() }
        // A file already on the phone has nothing to download.
        if (!song.isOnDevice) {
            MenuRow(
                if (downloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                if (downloaded) "Remove from device" else "Download to device",
            ) { close(); onDownload() }
        }
        // Radio, artist pages and share links are all YouTube's. A podcast
        // episode or a phone file offered them would fail quietly or share
        // a link to nothing.
        if (song.isYouTube) {
            MenuRow(Icons.Rounded.Radio, "Start radio") { close(); onStartRadio() }
            MenuRow(Icons.Rounded.Person, "Go to artist") { close(); onGoToArtist() }
        }
    }
    }
    }
}

@Composable
private fun MenuRow(icon: ImageVector, label: String, about: String? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(if (about == null) 52.dp else 60.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column {
            Text(label, fontSize = 15.sp)
            if (about != null) Text(about, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
