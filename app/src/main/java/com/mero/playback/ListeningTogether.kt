package com.mero.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import com.mero.data.friends.Arrivals
import com.mero.data.friends.FollowPlayer
import com.mero.data.friends.FriendNews
import com.mero.data.friends.FriendStarts
import com.mero.data.friends.FriendsController
import com.mero.data.friends.MyPlayback
import com.mero.data.friends.Presence
import com.mero.data.friends.Queued
import com.mero.data.friends.Want
import com.mero.data.friends.allowed
import com.mero.data.friends.friendSpot
import com.mero.data.live.LiveLink
import com.mero.domain.Origin
import com.mero.domain.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Friends and the player: tells the site what plays here, does what listening friends ask, and, listening along, keeps this
 * player where the friend's is. Here in the service rather than on the screen, because the phone is usually in a pocket.
 */
class ListeningTogether(
    private val player: ExoPlayer,
    private val friends: FriendsController,
    private val live: LiveLink,
    private val scope: CoroutineScope,
    /** Finds a song's address ahead of time, so the friend's next one starts here without a wait. */
    private val prefetch: (String) -> Unit,
) {
    private val look = Channel<Unit>(Channel.CONFLATED)
    private val tell = Channel<Unit>(Channel.CONFLATED)
    private var tellNow = false

    fun start() {
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                    )
                ) {
                    friends.upNext.value = player.comingUp().take(MAX_NEXT).map { songFrom(player.getMediaItemAt(it)) }
                        .filter { it.isYouTube }.map { Queued.of(it, friends.addedBy.value[it.id]?.id) }
                    tell.trySend(Unit)
                }
                // Pressed play again after a pause of one's own: back to where the friend is, now.
                if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && player.playWhenReady) friends.hostMoved.trySend(Unit)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                scope.launch { friends.songChanged(mediaItem?.mediaId) }
            }
        })
        scope.launch { lookAtFriends() }
        scope.launch { tellFriends() }
        scope.launch {
            live.friends.collect {
                when (it) {
                    "host" -> friends.hostMoved.trySend(Unit)
                    "wants" -> { tellNow = true; tell.trySend(Unit) }
                    else -> look.trySend(Unit)
                }
            }
        }
        scope.launch { live.onScreen.collect { if (it) look.trySend(Unit) } }
        scope.launch { friends.edits.collect(::carryOut) }
        scope.launch {
            friends.overview.map { it?.following }.distinctUntilChanged().collectLatest { f ->
                if (f != null) friends.follow(f.host, follower) { if (live.connected) 8_000 else 2_000 }
            }
        }
        scope.launch { friends.shared.map { it?.next?.firstOrNull()?.video }.distinctUntilChanged().collect { if (it != null) prefetch(it) } }
        // The music goes on at the computer: following a friend would start it here again.
        scope.launch { live.pause.collect { friends.overview.value?.following?.let { friends.stopListening(it.host.id) } } }
    }

    /** On screen, and while music is shared, friends are looked at now and then; the live connection says when it cannot wait. */
    private suspend fun lookAtFriends() {
        val arrivals = Arrivals()
        val starts = FriendStarts()
        while (true) {
            val o = friends.overview.value
            if (live.onScreen.value || player.playWhenReady || o?.following != null || friends.leaving || friends.listeners > 0) {
                val before = friends.listeners
                friends.refresh()
                if (friends.listeners > 0 && before == 0) { tellNow = true; tell.trySend(Unit) } // they need what comes next
                friends.overview.value?.let {
                    (arrivals.look(it, friends.removed) + starts.look(it).map(FriendNews::Started)).forEach { n ->
                        if (n is FriendNews.Joined) friends.removed -= n.who.id
                        friends.news.tryEmit(n)
                    }
                }
            }
            val wait = when {
                live.onScreen.value -> if (live.connected) 30_000L else 10_000L
                live.connected -> 5 * 60_000L
                else -> 60_000L
            }
            withTimeoutOrNull(wait) { look.receive() }
        }
    }

    private suspend fun tellFriends() {
        while (true) {
            withTimeoutOrNull(5_000) { tell.receive() }
            val item = player.currentMediaItem ?: continue
            val song = songFrom(item)
            val force = tellNow
            tellNow = false
            val wants = if (song.isYouTube) {
                val on = player.playWhenReady && player.playbackState != Player.STATE_IDLE
                friends.report(song.id, song.title, song.artist, song.thumbnailUrl, player.duration.coerceAtLeast(0), player.currentPosition, on, friends.upNext.value, force)
            } else {
                // A file on this phone: friends can't hear it, and wait for the next song they can.
                val last = friends.sent ?: continue
                if (!last.playing && !force && lastFile == song.id) continue
                lastFile = song.id
                val left = (player.duration - player.currentPosition).takeIf { player.duration > 0 } ?: 0
                friends.report(last.video, lastTitle.first, lastTitle.second, lastTitle.third, 0, last.positionMs, false, friends.upNext.value, true, left)
            }
            if (song.isYouTube) { lastTitle = Triple(song.title, song.artist, song.thumbnailUrl); lastFile = null }
            val control = friends.overview.value?.me?.control == true
            wants.filter { allowed(it, friends.addedBy.value, control) }.forEach(::carryOut)
            if (wants.isNotEmpty()) { tellNow = true; tell.trySend(Unit) } // done, and here is how it looks now
        }
    }

    private var lastTitle = Triple("", "", null as String?)
    /** The phone-only song friends were last told of. */
    private var lastFile: String? = null

    private fun carryOut(want: Want) {
        when (want.kind) {
            "add" -> want.song?.let { add(it.song().copy(origin = Origin.LISTEN_ALONG), want) }
            "remove" -> placeOf(want.video)?.let(player::removeMediaItem)
            "move" -> placeOf(want.video)?.let { player.moveUpcoming(it, want.to) }
            "next" -> player.seekToNextMediaItem()
            "previous" -> if (player.currentPosition < 3_000) player.seekToPreviousMediaItem() else player.seekTo(0)
            "pause" -> player.pause()
            "play" -> player.play()
            "seek" -> player.seekTo(want.positionMs)
            "mine" -> own?.let { (songs, index, at) ->
                own = null
                friends.ownKept.value = false
                player.setMediaItems(songs, index, at)
                player.prepare()
                player.play()
            }
        }
    }

    private fun placeOf(video: String?) = player.comingUp().firstOrNull { player.getMediaItemAt(it).mediaId == video }

    private fun add(song: Song, want: Want) {
        if (player.currentMediaItem?.mediaId == song.id) return
        // Already on its way: brought forward rather than played twice.
        placeOf(song.id)?.let(player::removeMediaItem)
        val added = friends.addedBy.value
        val spot = friendSpot(player.comingUp().map { player.getMediaItemAt(it).mediaId }, added.keys)
        friends.addedBy.value = added + (song.id to want.by)
        player.addUpcoming(mediaItemFor(song), spot)
        if (want.by.id != friends.overview.value?.me?.id) friends.news.tryEmit(FriendNews.Added(want.by, Queued.of(song, want.by.id)))
    }

    /** What played here before a friend's music did, and where in it. */
    private var own: Triple<List<MediaItem>, Int, Long>? = null
    /** The friend's song put on last: anything else here is this person's own. */
    private var lastPut: String? = null

    private fun keepOwn() {
        if (player.mediaItemCount == 0 || player.currentMediaItem?.mediaId == lastPut) return
        own = Triple(List(player.mediaItemCount, player::getMediaItemAt), player.currentMediaItemIndex, player.currentPosition)
        friends.ownKept.value = true
    }

    private val follower = object : FollowPlayer {
        override val now
            get() = MyPlayback(player.currentMediaItem?.mediaId, player.currentPosition, player.playWhenReady, player.playbackState == Player.STATE_BUFFERING)

        override fun play(host: Presence, positionMs: Long) {
            val song = Song(id = host.video, title = host.title, artist = host.artist, durationSec = (host.durationMs / 1000).toInt(), thumbnailUrl = host.thumb, origin = Origin.LISTEN_ALONG)
            keepOwn()
            lastPut = song.id
            player.setMediaItem(mediaItemFor(song), positionMs)
            player.prepare()
            player.play()
        }

        override fun keepOnlyThis() {
            if (player.mediaItemCount < 2) return
            keepOwn()
            lastPut = player.currentMediaItem?.mediaId
            player.removeMediaItems(player.currentMediaItemIndex + 1, player.mediaItemCount)
            player.removeMediaItems(0, player.currentMediaItemIndex)
        }

        override fun seekTo(ms: Long) = player.seekTo(ms)
        override fun pause() = player.pause()
        override fun resume() = player.play()
    }

    private companion object {
        /** The site keeps no more. */
        const val MAX_NEXT = 20
    }
}

/** Where the songs still to come are, in the order they will play: with shuffle on, not the order they stand in. */
internal fun Player.comingUp(): List<Int> = buildList {
    if (mediaItemCount == 0) return@buildList
    var i = currentMediaItemIndex
    while (size < mediaItemCount) {
        i = currentTimeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffleModeEnabled)
        if (i == C.INDEX_UNSET) break
        add(i)
    }
}

/** Puts [item] after the first [spot] songs to come. */
@OptIn(UnstableApi::class)
internal fun ExoPlayer.addUpcoming(item: MediaItem, spot: Int) {
    if (!shuffleModeEnabled) return addMediaItem(currentMediaItemIndex + 1 + spot, item)
    addMediaItem(item)
    moveUpcoming(mediaItemCount - 1, spot)
}

/** Moves the song at [index] to the [to]th place of those to come. */
@OptIn(UnstableApi::class)
internal fun ExoPlayer.moveUpcoming(index: Int, to: Int) {
    if (!shuffleModeEnabled) return moveMediaItem(index, (currentMediaItemIndex + 1 + to).coerceAtMost(mediaItemCount - 1))
    // With shuffle on the songs stay where they stand and the order they are dealt in changes.
    val order = ArrayList<Int>(mediaItemCount)
    var i = currentTimeline.getFirstWindowIndex(true)
    while (i != C.INDEX_UNSET) {
        order += i
        i = currentTimeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
    }
    order.remove(index)
    order.add((order.indexOf(currentMediaItemIndex) + 1 + to).coerceAtMost(order.size), index)
    setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), 0))
}
