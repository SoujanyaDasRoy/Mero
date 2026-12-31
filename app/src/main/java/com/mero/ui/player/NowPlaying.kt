package com.mero.ui.player

import androidx.compose.foundation.background
import androidx.compose.ui.semantics.Role
import com.mero.ui.components.rememberBackdrop
import com.mero.ui.components.backdropOnly
import com.mero.ui.components.Tab
import com.mero.ui.components.LocalGlass
import com.mero.ui.components.GlassTabBar
import com.mero.ui.components.fadingMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.domain.RepeatMode
import com.mero.domain.Song
import com.mero.domain.asClock
import com.mero.ui.components.Artwork
import com.mero.ui.theme.LocalMeroExtras

/** The three Now Playing directions from `Player.dc.html`. */
/**
 * The Now Playing layouts, named for what they do.
 *
 * They used to be "A · Standard", "B · Full-bleed" and "C · Queue-forward" —
 * the names a design file gives options while someone is choosing between
 * them, not names that tell a person what they will get. The enum names are
 * unchanged so a saved choice still means what it meant.
 */
enum class PlayerVariant(val label: String, val description: String) {
    Standard("Classic", "Square cover, controls below"),
    FullBleed("Immersive", "Cover fills the top of the screen"),
    QueueForward("Up Next", "What is coming, under the controls"),
    Compact("One-handed", "Everything low, within reach of a thumb"),
}

/** Everything a Now Playing variant needs. Mirrors the design component's props. */
data class PlayerUi(
    val song: Song,
    val source: String,
    val playing: Boolean,
    val liked: Boolean,
    val shuffle: Boolean,
    val repeat: RepeatMode,
    val upNext: List<Song>,
    /** e.g. "Opus · 160 kbps" — what the stream actually resolved to. */
    val qualityLabel: String? = null,
    /** Extraction/buffering in flight — the play button shows a spinner. */
    val buffering: Boolean = false,
    /**
     * Duration reported by the player itself. InnerTube's metadata duration
     * disagrees with the real stream often enough to visibly desync the
     * progress bar, so this wins whenever it's known.
     */
    val durationSec: Int = 0,
    /** Where the sound is going, for the output button. */
    val output: com.mero.playback.OutputDevice? = null,
    /** Music shared with friends: who, and what the pill says. */
    val together: com.mero.data.friends.Together? = null,
    val pill: String = "",
    /** One line under the seek bar while music is shared: what comes next, or why it stopped. */
    val note: PlayerNote? = null,
    /** A friend's music, theirs to skip and, unless they allow it, theirs only. */
    val canSkip: Boolean = true,
    /** The friend plays something this phone can't. */
    val dim: Boolean = false,
) {
    val effectiveDurationSec: Int
        get() = if (durationSec > 0) durationSec else song.durationSec
}

/** [who], a [cover] or an [icon], then two short lines and at most one thing to do. */
data class PlayerNote(
    val title: String,
    val line: String,
    val who: com.mero.data.friends.Person? = null,
    val cover: String? = null,
    val icon: ImageVector? = null,
    /** On this phone's clock: the time left is counted down after [line]. */
    val until: Long? = null,
    val action: Pair<String, () -> Unit>? = null,
)

/**
 * The play position, read late.
 *
 * Deliberately a lambda rather than an `Int` on [PlayerUi]: it changes twice a
 * second, and as a field it gave the whole data class a new identity on every
 * tick, so all three player layouts recomposed at 2Hz to move one bar. Passed
 * this way, the only composable that reads it is [SeekBar].
 */
typealias PositionSec = () -> Int

data class PlayerActions(
    val onCollapse: () -> Unit,
    val onPlayPause: () -> Unit,
    val onPrev: () -> Unit,
    val onNext: () -> Unit,
    val onSeek: (Float) -> Unit,
    val onLike: () -> Unit,
    val onShuffle: () -> Unit,
    val onRepeat: () -> Unit,
    val onQueue: () -> Unit,
    val onLyrics: () -> Unit,
    val onEqualizer: () -> Unit = {},
    val onSleepTimer: () -> Unit = {},
    /** Opens search for the artist whose name was tapped. */
    val onArtist: (String) -> Unit = {},
    val onMore: () -> Unit = {},
    /** The plus beside the heart: opens "add to playlist" for the song playing. */
    val onAddToPlaylist: () -> Unit = {},
    /** Opens the phone's "play on" panel. */
    val onOutput: () -> Unit = {},
    /** Opens the Listening together sheet. */
    val onTogether: () -> Unit = {},
)

@Composable
fun NowPlayingScreen(
    variant: PlayerVariant,
    ui: PlayerUi,
    position: PositionSec,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) = when (variant) {
    PlayerVariant.Standard ->
        StandardPlayer(ui, position, actions, modifier)
    PlayerVariant.FullBleed ->
        FullBleedPlayer(ui, position, actions, modifier)
    PlayerVariant.QueueForward -> QueueForwardPlayer(ui, position, actions, modifier)
    PlayerVariant.Compact ->
        CompactPlayer(ui, position, actions, modifier)
}

/* ------------------------------- A · Standard ------------------------------ */

@Composable
private fun StandardPlayer(
    ui: PlayerUi,
    position: PositionSec,
    actions: PlayerActions,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val fallbackTint = LocalMeroExtras.current.playerTint

    // Take the backdrop from the artwork, falling back to the accent tint until
    // (or unless) a colour can be pulled from the cover.
    var coverTint by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(ui.song.thumbnailUrl) {
        coverTint = coverAccentColor(ui.song.thumbnailUrl)?.asPlayerBackdrop()
    }
    val tint by animateColorAsState(
        targetValue = coverTint ?: fallbackTint,
        animationSpec = tween(600),
        label = "playerBackdrop",
    )

    // The backdrop is a wash over the theme's own surface, not a replacement
    // for it. Painted at full strength it followed only the album art, so a
    // dark cover put a near-black band across the top of a light theme and the
    // "playing from" line and the overflow button vanished into it.
    val backdrop = backdropOver(tint, scheme.surfaceContainer, scheme.surface.luminance() > 0.5f)
    // Fades in from the page colour and back out, so it meets the system bars without a seam.
    val page = scheme.background

    BoxWithConstraints(modifier) {
    // On a short screen the cover gives way, not the buttons under it, which need this much.
    val coverMax = (maxHeight - (if (ui.note != null) 484 else 432).dp).coerceAtLeast(120.dp)
    Column(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to page,
                    0.18f to backdrop,
                    0.55f to backdrop,
                    1f to page,
                ),
            ),
    ) {
        PlayerTopBar(
            source = ui.source,
            centred = true,
            onCollapse = actions.onCollapse,
            onMore = actions.onMore,
            ui = ui,
            onTogether = actions.onTogether,
        )

        // Artwork sits high, not centred — Tidal-style.
        Spacer(Modifier.height(20.dp))
        CoverGestures(
            ui.liked, actions.onLike, actions.onPrev, actions.onNext,
            Modifier
                .align(Alignment.CenterHorizontally)
                .dimmed(ui)
                .padding(horizontal = 28.dp)
                .widthIn(max = coverMax)
                .fillMaxWidth(),
        ) {
            Artwork(
                ui.song.thumbnailUrl,
                size = 330,
                radius = 16,
                standIn = BAR_COVER.value.toInt(),
                modifier = Modifier
                    .sheetCover(16.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f),
            )
        }

        // Middle block: what's playing, and where you are in it.
        Spacer(Modifier.weight(1f))
        Column(Modifier.padding(horizontal = 28.dp)) {
            TitleBlock(
                song = ui.song,
                liked = ui.liked,
                onLike = actions.onLike,
                onAdd = actions.onAddToPlaylist,
                onArtist = actions.onArtist,
                titleSize = 24,
                titleLineHeight = 32,
                artistSize = 16,
            )
            Spacer(Modifier.height(18.dp))
            SeekBar(ui, position, actions.onSeek, thumb = 16)
        }

        // Transport sits low.
        Spacer(Modifier.weight(1f))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShuffleButton(ui.shuffle, actions.onShuffle, 48, enabled = ui.together?.following != true)
            SkipButton(Icons.Rounded.SkipPrevious, "Previous", actions.onPrev, 56, 40, ui.canSkip)
            PlayButton(ui.playing, actions.onPlayPause, 76, 42, CircleShape, ui.buffering)
            SkipButton(Icons.Rounded.SkipNext, "Next", actions.onNext, 56, 40, ui.canSkip)
            RepeatButton(ui.repeat, actions.onRepeat, 48, enabled = ui.together?.following != true)
        }

        Spacer(Modifier.height(20.dp))
        if (ui.qualityLabel != null) {
            Text(
                ui.qualityLabel,
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                fontSize = 11.sp,
                letterSpacing = 0.5.sp,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        PlayerToolsRow(actions, ui.output, ui.song.thumbnailUrl)
        Spacer(Modifier.height(8.dp))
    }
    }
}


/* ------------------------------ B · Full-bleed ----------------------------- */

@Composable
private fun FullBleedPlayer(
    ui: PlayerUi,
    position: PositionSec,
    actions: PlayerActions,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme

    Column(
        modifier
            .fillMaxSize()
            .background(scheme.surfaceContainer),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(430.dp),
        ) {
            CoverGestures(ui.liked, actions.onLike, actions.onPrev, actions.onNext, Modifier.fillMaxSize().dimmed(ui)) {
                Artwork(
                    ui.song.thumbnailUrl,
                    size = 430,
                    radius = 0,
                    standIn = BAR_COVER.value.toInt(),
                    modifier = Modifier.sheetCover(0.dp).fillMaxSize(),
                )
            }
            // Fade the bottom 160dp of the art into the surface.
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(160.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.96f to scheme.surfaceContainer,
                        ),
                    ),
            )
            Row(
                Modifier
                    .sheetLate()
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScrimIconButton(Icons.Rounded.KeyboardArrowDown, "Collapse", actions.onCollapse)
                PillPlace(ui, actions.onTogether, Modifier.weight(1f))
                ScrimIconButton(Icons.Rounded.MoreVert, "More", actions.onMore)
            }
        }

        Column(
            Modifier
                .weight(1f)
                .padding(start = 24.dp, end = 24.dp, bottom = 4.dp),
        ) {
            Text(
                ui.source.uppercase(),
                fontSize = 11.sp,
                letterSpacing = 0.5.sp,
                color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            TitleBlock(
                song = ui.song,
                liked = ui.liked,
                onLike = actions.onLike,
                onAdd = actions.onAddToPlaylist,
                onArtist = actions.onArtist,
                titleSize = 28,
                titleLineHeight = 36,
                artistSize = 16,
                titleLetterSpacing = (-0.2).sp.value,
            )

            Spacer(Modifier.height(24.dp))
            SeekBar(ui, position, actions.onSeek, thumb = 16)

            Spacer(Modifier.weight(1f))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ShuffleButton(ui.shuffle, actions.onShuffle, 48, enabled = ui.together?.following != true)
                SkipButton(Icons.Rounded.SkipPrevious, "Previous", actions.onPrev, 56, 36, ui.canSkip)
                // Rounded square, not a circle — the one shape difference between variants.
                PlayButton(
                    ui.playing, actions.onPlayPause,
                    64, 36, RoundedCornerShape(20.dp), ui.buffering,
                )
                SkipButton(Icons.Rounded.SkipNext, "Next", actions.onNext, 56, 36, ui.canSkip)
                RepeatButton(ui.repeat, actions.onRepeat, 48, enabled = ui.together?.following != true)
            }

            Spacer(Modifier.height(10.dp))
            PlayerToolsRow(actions, ui.output, ui.song.thumbnailUrl, horizontalPadding = 0)
        }
        Spacer(Modifier.height(8.dp))
    }
}

/* ---------------------------- C · Queue-forward ---------------------------- */

@Composable
private fun QueueForwardPlayer(
    ui: PlayerUi,
    position: PositionSec,
    actions: PlayerActions,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme

    Column(
        modifier
            .fillMaxSize()
            .background(scheme.surfaceContainer),
    ) {
        PlayerTopBar(
            source = ui.source,
            centred = false,
            onCollapse = actions.onCollapse,
            onMore = actions.onMore,
            ui = ui,
            onTogether = actions.onTogether,
            height = 48,
        )

        Spacer(Modifier.height(8.dp))
        CoverGestures(ui.liked, actions.onLike, actions.onPrev, actions.onNext, Modifier.fillMaxWidth().dimmed(ui)) {
            Artwork(ui.song.thumbnailUrl, size = 200, radius = 12, standIn = BAR_COVER.value.toInt(), modifier = Modifier.sheetCover(12.dp))
        }

        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp)) {
            Text(
                ui.song.title,
                Modifier.fillMaxWidth(),
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Clickable, like the other layouts. This one drew the artist as
            // plain text, so tapping a name here did nothing while the same
            // tap searched for them everywhere else.
            Text(
                ui.song.artist,
                Modifier
                    .fillMaxWidth()
                    .clickable { actions.onArtist(ui.song.artist.substringBefore(",").trim()) },
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = scheme.primary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp)) {
            SeekBar(ui, position, actions.onSeek, thumb = 12, timeSize = 11)
        }

        // Like and Lyrics ride in the transport row here; shuffle and repeat move
        // into the Up-next card header.
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = actions.onLike, modifier = Modifier.size(44.dp)) {
                Icon(
                    if (ui.liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (ui.liked) "Unlike" else "Like",
                    modifier = Modifier.size(22.dp),
                    tint = scheme.primary,
                )
            }
            SkipButton(Icons.Rounded.SkipPrevious, "Previous", actions.onPrev, 48, 32, ui.canSkip)
            PlayButton(ui.playing, actions.onPlayPause, 60, 34, CircleShape, ui.buffering)
            SkipButton(Icons.Rounded.SkipNext, "Next", actions.onNext, 48, 32, ui.canSkip)
            IconButton(onClick = actions.onLyrics, modifier = Modifier.size(44.dp)) {
                Icon(
                    Icons.Rounded.Lyrics,
                    "Lyrics",
                    Modifier.size(22.dp),
                    tint = scheme.onSurfaceVariant,
                )
            }
        }

        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 12.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(scheme.surfaceContainerHigh),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Up next", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                ShuffleButton(ui.shuffle, actions.onShuffle, 36, enabled = ui.together?.following != true, icon = 20)
                RepeatButton(ui.repeat, actions.onRepeat, 36, enabled = ui.together?.following != true, icon = 20)
                // The equalizer and the sleep timer used to exist in the
                // Classic layout only, so choosing a different one quietly
                // took two features away.
                IconButton(onClick = actions.onOutput, modifier = Modifier.size(36.dp)) {
                    Icon(
                        outputIcon(ui.output),
                        "Play on " + (ui.output?.name ?: "another device"),
                        Modifier.size(20.dp),
                        tint = scheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = actions.onEqualizer, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Rounded.GraphicEq,
                        "Equalizer",
                        Modifier.size(20.dp),
                        tint = scheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = actions.onSleepTimer, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Rounded.Bedtime,
                        "Sleep timer",
                        Modifier.size(20.dp),
                        tint = scheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = actions.onQueue, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Rounded.QueueMusic,
                        "Open queue",
                        Modifier.size(20.dp),
                        tint = scheme.onSurfaceVariant,
                    )
                }
            }
            LazyColumn {
                items(ui.upNext, key = { it.id }) { song ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Artwork(song.thumbnailUrl, 40)
                        Column(Modifier.weight(1f)) {
                            Text(
                                song.title,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                song.artist,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            Icons.Rounded.DragHandle,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = scheme.outline,
                        )
                    }
                }
            }
        }
    }
}

/* --------------------------------- shared --------------------------------- */

@Composable
private fun PlayerTopBar(
    source: String,
    centred: Boolean,
    onCollapse: () -> Unit,
    onMore: () -> Unit,
    ui: PlayerUi,
    onTogether: () -> Unit,
    height: Int = 56,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .sheetLate()
            .fillMaxWidth()
            .height(height.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onCollapse) {
            Icon(Icons.Rounded.KeyboardArrowDown, "Collapse", tint = scheme.onSurfaceVariant)
        }
        if (ui.together != null) {
            PillPlace(ui, onTogether, Modifier.weight(1f))
        } else if (centred) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "PLAYING FROM",
                    fontSize = 11.sp,
                    letterSpacing = 0.5.sp,
                    color = scheme.onSurfaceVariant,
                )
                Text(
                    source,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Text(
                source,
                Modifier.weight(1f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onMore) {
            Icon(Icons.Rounded.MoreVert, "More", tint = scheme.onSurfaceVariant)
        }
    }
}

/** The middle of the top bar: whom you listen with, or nothing. */
@Composable
private fun PillPlace(ui: PlayerUi, onTogether: () -> Unit, modifier: Modifier) = Box(modifier.padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
    ui.together?.let { com.mero.ui.friends.TogetherPill(it, ui.pill, onTogether) }
}

@Composable
private fun NoteLine(note: PlayerNote) {
    val scheme = MaterialTheme.colorScheme
    val left by androidx.compose.runtime.produceState(0L, note.until) {
        value = 0L // the last note's countdown is not this one's
        while (note.until != null) {
            value = note.until - System.currentTimeMillis()
            kotlinx.coroutines.delay(500)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            note.who != null -> com.mero.ui.friends.Avatar(note.who.name, note.who.id, 36)
            note.icon != null -> Box(Modifier.size(36.dp).clip(CircleShape).background(scheme.secondaryContainer), contentAlignment = Alignment.Center) {
                Icon(note.icon, null, Modifier.size(20.dp), tint = scheme.onSecondaryContainer)
            }
            else -> Artwork(note.cover, 36, radius = 10)
        }
        Column(Modifier.weight(1f)) {
            Text(note.title, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                note.line + if (left > 0) ", in " + (left / 1000).toInt().asClock() else "",
                fontSize = 13.sp, lineHeight = 17.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        note.action?.let { (label, does) -> androidx.compose.material3.TextButton(onClick = does) { Text(label, fontWeight = FontWeight.SemiBold) } }
    }
}

@Composable
private fun TitleBlock(
    song: Song,
    liked: Boolean,
    onLike: () -> Unit,
    onAdd: () -> Unit,
    onArtist: (String) -> Unit = {},
    titleSize: Int,
    titleLineHeight: Int,
    artistSize: Int,
    titleLetterSpacing: Float = 0f,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            // Long titles and credit lists scroll rather than being cut off,
            // the way other music players handle it.
            Text(
                song.title,
                Modifier.fadingMarquee(),
                fontSize = titleSize.sp,
                lineHeight = titleLineHeight.sp,
                letterSpacing = titleLetterSpacing.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            // The artist is a way into their catalogue, not a caption. It is
            // tinted rather than underlined so it reads as a link without
            // shouting over the title above it.
            Text(
                song.artist,
                Modifier
                    .fadingMarquee()
                    .clickable(enabled = song.artist.isNotBlank()) { onArtist(song.artist) },
                fontSize = artistSize.sp,
                lineHeight = 24.sp,
                color = if (song.artist.isBlank()) scheme.onSurfaceVariant else scheme.primary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        // Like and add-to-playlist sit together, as on the computer.
        Row {
            IconButton(onClick = onLike) {
                Icon(
                    if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (liked) "Unlike" else "Like",
                    tint = scheme.primary,
                )
            }
            IconButton(onClick = onAdd) {
                Icon(Icons.Rounded.AddCircleOutline, contentDescription = "Add to playlist", tint = scheme.primary)
            }
        }
    }
}

/**
 * The seek bar: bars that move with the song ([SongBars]), with a pill where you are. Tap or drag to scrub.
 * Not [androidx.compose.material3.Slider] — M3's slider draws stop indicators and
 * a gap around the thumb in recent versions, which the design does not have.
 */
@Composable
private fun SeekBar(
    ui: PlayerUi,
    position: PositionSec,
    onSeek: (Float) -> Unit,
    thumb: Int,
    timeSize: Int = 12,
) {
    val scheme = MaterialTheme.colorScheme
    val duration = ui.effectiveDurationSec
    val positionSec = position()
    val pct = if (duration == 0) {
        0f
    } else {
        (positionSec.toFloat() / duration).coerceIn(0f, 1f)
    }
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .height((thumb * 2).dp)
                .pointerInput(Unit) {
                    detectTapGestures { onSeek((it.x / size.width).coerceIn(0f, 1f)) }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        onSeek((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                },
        ) {
            SongBars({ pct }, ui.playing, scheme.primary, scheme.onSurface.copy(alpha = 0.3f), scheme.onSurface, Modifier.fillMaxSize())
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                positionSec.asClock(),
                fontSize = timeSize.sp,
                color = scheme.onSurfaceVariant,
            )
            Text(
                duration.asClock(),
                fontSize = timeSize.sp,
                color = scheme.onSurfaceVariant,
            )
        }
        ui.note?.let { NoteLine(it) }
    }
}

private fun Modifier.dimmed(ui: PlayerUi) = if (ui.dim) alpha(0.45f) else this

@Composable
private fun PlayButton(
    playing: Boolean,
    onClick: () -> Unit,
    size: Int,
    icon: Int,
    shape: androidx.compose.ui.graphics.Shape,
    buffering: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(size.dp)
            .clip(shape)
            .background(scheme.primary)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        com.mero.ui.components.Morph(if (buffering) null else playing) { on ->
            if (on == null) {
                CircularProgressIndicator(
                    Modifier.size((icon - 6).dp),
                    color = scheme.onPrimary,
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    if (on) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (on) "Pause" else "Play",
                    modifier = Modifier.size(icon.dp),
                    tint = scheme.onPrimary,
                )
            }
        }
    }
}

@Composable
private fun SkipButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    box: Int,
    glyph: Int,
    enabled: Boolean = true,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(box.dp)) {
        Icon(icon, label, Modifier.size(glyph.dp))
    }
}

@Composable
private fun ShuffleButton(on: Boolean, onClick: () -> Unit, box: Int, icon: Int = 24, enabled: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(box.dp)) {
        Icon(
            Icons.Rounded.Shuffle,
            contentDescription = "Shuffle",
            modifier = Modifier.size(icon.dp),
            tint = if (!enabled) scheme.onSurface.copy(alpha = 0.38f) else if (on) scheme.primary else scheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RepeatButton(mode: RepeatMode, onClick: () -> Unit, box: Int, icon: Int = 24, enabled: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(box.dp)) {
        Icon(
            if (mode == RepeatMode.One) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            contentDescription = "Repeat",
            modifier = Modifier.size(icon.dp),
            tint = if (!enabled) scheme.onSurface.copy(alpha = 0.38f) else if (mode == RepeatMode.Off) scheme.onSurfaceVariant else scheme.primary,
        )
    }
}

@Composable
private fun TextIconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = scheme.onSurfaceVariant)
        Text(
            label,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = scheme.onSurfaceVariant,
        )
    }
}


/** Translucent scrim button for controls sitting on top of full-bleed artwork. */
@Composable
private fun ScrimIconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Color(0xFF141218).copy(alpha = 0.42f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = Color(0xFFEDE7F0))
    }
}

/**
 * One of the four tools under the transport controls.
 *
 * Equal width, icon over label, tinted from the theme rather than a fixed
 * colour so it holds up in light mode as well as dark.
 */
@Composable
private fun PlayerTool(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, Modifier.size(21.dp), tint = scheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            fontSize = 11.sp,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Mixes an artwork colour into the surface it sits on.
 *
 * A light theme gets a hint of the cover; a dark one keeps the fuller wash it
 * was designed around. Either way the result is anchored to the theme, so text
 * drawn on it stays readable whatever the album art happens to be.
 */
private fun backdropOver(tint: Color, surface: Color, lightTheme: Boolean): Color =
    tint.copy(alpha = if (lightTheme) 0.22f else 0.85f).compositeOver(surface)

/* ------------------------------ One-handed -------------------------------- */

/**
 * The same player, pushed to the bottom of the screen.
 *
 * Phones have outgrown the hand holding them: on a 6.7" display the play
 * button in every other layout sits near the middle, which is a stretch, and
 * the collapse arrow is in the top corner, which is not reachable at all. Here
 * the artwork takes the slack at the top and everything you touch is in the
 * lower third, with a larger transport row because that is the part used
 * without looking.
 */
@Composable
private fun CompactPlayer(
    ui: PlayerUi,
    position: PositionSec,
    actions: PlayerActions,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme

    Column(
        modifier
            .fillMaxSize()
            .background(scheme.surfaceContainer),
    ) {
        PlayerTopBar(
            source = ui.source,
            centred = true,
            onCollapse = actions.onCollapse,
            onMore = actions.onMore,
            ui = ui,
            onTogether = actions.onTogether,
        )

        // The art gets whatever is left, and shrinks first on a short screen —
        // it is the one element here that can lose height without costing
        // anyone a control.
        CoverGestures(
            ui.liked, actions.onLike, actions.onPrev, actions.onNext,
            Modifier
                .weight(1f)
                .dimmed(ui)
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 12.dp),
        ) {
            Artwork(
                ui.song.thumbnailUrl,
                size = 300,
                radius = 24,
                standIn = BAR_COVER.value.toInt(),
                modifier = Modifier
                    .sheetCover(24.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f),
            )
        }

        Column(Modifier.padding(horizontal = 28.dp)) {
            TitleBlock(
                song = ui.song,
                liked = ui.liked,
                onLike = actions.onLike,
                onAdd = actions.onAddToPlaylist,
                onArtist = actions.onArtist,
                titleSize = 22,
                titleLineHeight = 28,
                artistSize = 15,
            )
            Spacer(Modifier.height(14.dp))
            SeekBar(ui, position, actions.onSeek, thumb = 16)
            Spacer(Modifier.height(10.dp))

            // Bigger than the other layouts': this row is the reason for the
            // layout, and it is the part people press without looking.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ShuffleButton(ui.shuffle, actions.onShuffle, 52, enabled = ui.together?.following != true)
                SkipButton(Icons.Rounded.SkipPrevious, "Previous", actions.onPrev, 60, 38, ui.canSkip)
                PlayButton(ui.playing, actions.onPlayPause, 76, 40, CircleShape, ui.buffering)
                SkipButton(Icons.Rounded.SkipNext, "Next", actions.onNext, 60, 38, ui.canSkip)
                RepeatButton(ui.repeat, actions.onRepeat, 52, enabled = ui.together?.following != true)
            }

            Spacer(Modifier.height(10.dp))
        }
        PlayerToolsRow(actions, ui.output, ui.song.thumbnailUrl, horizontalPadding = 12)
        Spacer(Modifier.height(12.dp))
    }
}


/**
 * Lyrics, Equalizer, Sleep and Queue — the four places the player can take you.
 *
 * Shared by every layout, because it was not: Classic had all four, Immersive
 * and One-handed offered two as pills, and Up Next hid the queue behind an
 * unlabelled icon. Choosing a layout is a choice about where the artwork goes;
 * it should not also decide whether the equalizer and the sleep timer exist.
 */
@Composable
private fun PlayerToolsRow(
    actions: PlayerActions,
    output: com.mero.playback.OutputDevice?,
    cover: String?,
    horizontalPadding: Int = 8,
) {
    if (LocalGlass.current) {
        // The same bar and lens as the app's tabs, with the song's own cover as the colour behind the glass.
        val behind = rememberBackdrop()
        val tools = listOf(
            Tab(output?.name ?: "Output", outputIcon(output), outputIcon(output)) to actions.onOutput,
            Tab("Lyrics", Icons.Rounded.Lyrics, Icons.Rounded.Lyrics) to actions.onLyrics,
            Tab("Equalizer", Icons.Rounded.GraphicEq, Icons.Rounded.GraphicEq) to actions.onEqualizer,
            Tab("Sleep", Icons.Rounded.Bedtime, Icons.Rounded.Bedtime) to actions.onSleepTimer,
            Tab("Queue", Icons.Rounded.QueueMusic, Icons.Rounded.QueueMusic) to actions.onQueue,
        )
        Box(Modifier.fillMaxWidth().padding(horizontal = if (horizontalPadding == 0) 0.dp else 16.dp, vertical = 4.dp)) {
            Box(Modifier.matchParentSize().backdropOnly(behind, spill = 24.dp)) {
                Artwork(cover, size = 60, radius = 0, modifier = Modifier.fillMaxSize())
            }
            GlassTabBar(tools.map { it.first }, on = -1, behind = behind, onPick = { tools[it].second() }, role = Role.Button)
        }
        return
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // First, and labelled with the device rather than the word "Output":
        // "Pixel Buds" answers "where is this playing?" before anyone asks.
        PlayerTool(
            outputIcon(output),
            output?.name ?: "Output",
            actions.onOutput,
            Modifier.weight(1f),
        )
        PlayerTool(Icons.Rounded.Lyrics, "Lyrics", actions.onLyrics, Modifier.weight(1f))
        PlayerTool(Icons.Rounded.GraphicEq, "Equalizer", actions.onEqualizer, Modifier.weight(1f))
        PlayerTool(Icons.Rounded.Bedtime, "Sleep", actions.onSleepTimer, Modifier.weight(1f))
        PlayerTool(Icons.Rounded.QueueMusic, "Queue", actions.onQueue, Modifier.weight(1f))
    }
}

private fun outputIcon(output: com.mero.playback.OutputDevice?): androidx.compose.ui.graphics.vector.ImageVector =
    when (output?.kind) {
        com.mero.playback.OutputDevice.Kind.Bluetooth -> Icons.Rounded.Bluetooth
        com.mero.playback.OutputDevice.Kind.Wired -> Icons.Rounded.Headphones
        com.mero.playback.OutputDevice.Kind.Usb -> Icons.Rounded.Usb
        else -> Icons.Rounded.Speaker
    }
