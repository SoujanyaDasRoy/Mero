package com.mero.playback

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.mero.data.LibraryRepository
import com.mero.data.PlayRow
import com.mero.data.RadioRepository
import com.mero.data.friends.FriendsController
import com.mero.data.isHeard
import com.mero.data.isSkip
import com.mero.data.lastHour
import com.mero.data.playWeight
import com.mero.data.primaryArtist
import com.mero.domain.Origin
import com.mero.domain.Song
import com.mero.domain.isYouTubeId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A song in the player's list, as far as planning needs it. */
internal data class Listed(val id: String, val artist: String, val origin: Origin)

/** What to continue from (song ids, each with how much it counts) and whom the person has had enough of for now. */
internal data class SessionMood(val anchors: List<Pair<Double, String>>, val turnedDown: Set<String>)

private const val LOW = 5
private const val FULL = 15

/** How many songs to add when [ahead] are still to come. */
internal fun needed(ahead: Int): Int = if (ahead >= LOW) 0 else FULL - ahead

/** Where a song added by hand goes among those to come: after the last one a person put there, before Mero's own. */
internal fun ownSpot(ahead: List<Origin>): Int = ahead.indexOfLast { it == Origin.USER_CHOSE || it == Origin.LISTEN_ALONG } + 1

/**
 * What the music now is about. A list the person put on (more than three songs in a row) is followed as a whole: five
 * songs spread over it. Otherwise the last three songs they picked, the newest counting most (they may have changed their
 * mind; if they left it early, the song playing leads), and a little of up to three suggestions heard to the end. Never a
 * song left early. [hour] is the last hour's plays, newest first.
 */
internal fun moodOf(list: List<Listed>, at: Int, hour: List<PlayRow>): SessionMood {
    val latest = hour.distinctBy { it.trackId }
    val left = latest.filter { it.isSkip() }.mapTo(HashSet()) { it.trackId }
    val run = list.dropLastWhile { it.origin != Origin.USER_CHOSE }.takeLastWhile { it.origin == Origin.USER_CHOSE }
        .map { it.id }.filter { it !in left }.distinct()
    val now = list.getOrNull(at)
    val anchors = if (run.size > 3) {
        List(5) { i -> 1.0 to run[Math.round(i * (run.size - 1) / 4.0).toInt()] }.distinct()
    } else {
        val picked = latest.filter { it.origin == Origin.USER_CHOSE.name && playWeight(it.origin, it.listenedMs, it.durationMs, it.restarted, 0.0) > 0 }.map { it.trackId }
        // The newest pick was left early: what plays now came from it, so that leads, not the mood from before the pick.
        val pickLeft = latest.firstOrNull { it.origin == Origin.USER_CHOSE.name }?.let { it.trackId in left } == true
        val own = (listOfNotNull(now?.takeIf { it.origin == Origin.USER_CHOSE || pickLeft }?.id) + run.asReversed() + picked).filter { it !in left }.distinct().take(3)
        val liked = latest.filter { (it.origin == Origin.AUTO_QUEUE.name || it.origin == Origin.MIX.name) && it.isHeard() && it.trackId !in own }.take(3)
        own.mapIndexed { i, id -> listOf(1.0, 0.5, 0.3)[i] to id } + liked.map { 0.3 to it.trackId }
    }.ifEmpty { listOfNotNull(now?.let { 1.0 to it.id }) }
    val wantedArtists = list.filter { l -> l.origin == Origin.USER_CHOSE && anchors.any { it.second == l.id } }.mapTo(HashSet()) { it.artist }
    val turnedDown = hour.filter { it.isSkip() }.groupingBy { it.artistKey }.eachCount().filterValues { it >= 2 }.keys - wantedArtists
    return SessionMood(anchors, turnedDown)
}

/**
 * Which of the songs to come may be swapped for better ones: Mero's own suggestions, except the very next, which may
 * already be loading; of a mix only what the person turned down. A hidden song always goes, unless they queued it.
 */
internal fun replaceable(ahead: List<Listed>, turnedDown: Set<String>, hidden: Set<String>): List<Int> = ahead.indices.filter { i ->
    val s = ahead[i]
    when (s.origin) {
        Origin.USER_CHOSE, Origin.LISTEN_ALONG -> false
        Origin.AUTO_QUEUE -> i > 0 || s.id in hidden
        Origin.MIX -> s.id in hidden || i > 0 && s.artist in turnedDown
    }
}

/**
 * Endless play. Keeps songs coming in the player itself, so it goes on with the app closed: when fewer than five are left,
 * more are added, chosen from what this session is about ([moodOf]). A song left early, a like, or a song hidden plans the
 * suggestions still to come again. What the person queued is never touched.
 */
@OptIn(UnstableApi::class)
class QueueKeeper(
    private val player: ExoPlayer,
    private val library: LibraryRepository,
    private val radio: RadioRepository,
    private val friends: FriendsController,
    private val scope: CoroutineScope,
    private val endless: () -> Boolean,
) {
    private var job: Job? = null
    private var again = false
    private var replan = false
    private var waiting = false

    /** [news]: a song was hidden, or endless play was switched on. */
    fun start(news: Flow<Unit>) {
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) look()
            }
        })
        scope.launch { news.collect { look(replace = true) } }
        scope.launch { friends.overview.map { it?.following?.accepted == true }.distinctUntilChanged().collect { look() } }
        scope.launch {
            var before: Set<String>? = null
            library.liked.map { l -> l.mapTo(HashSet()) { it.id } }.distinctUntilChanged().collect { liked ->
                val now = player.currentMediaItem?.mediaId
                if (before?.contains(now) == false && now in liked) look(replace = true)
                before = liked
            }
        }
    }

    fun songSkipped() = look(replace = true)

    fun networkBack() {
        if (waiting) look()
    }

    private fun look(replace: Boolean = false) {
        replan = replan || replace
        again = true
        if (job?.isActive == true) return
        job = scope.launch {
            while (again) {
                again = false
                plan()
            }
        }
    }

    private fun may() = endless() && player.mediaItemCount > 0 && player.repeatMode == Player.REPEAT_MODE_OFF &&
        friends.overview.value?.following?.accepted != true

    private fun listed(i: Int): Listed = songFrom(player.getMediaItemAt(i)).let { Listed(it.id, primaryArtist(it), it.origin) }

    private suspend fun plan() {
        val redo = replan
        replan = false
        if (!may()) return
        val coming = player.comingUp()
        if (needed(coming.size) == 0 && !(redo && coming.any { listed(it).origin.let { o -> o == Origin.AUTO_QUEUE || o == Origin.MIX } })) return
        // Skipping through several songs plans once, and the log has the last skip by then.
        if (coming.isNotEmpty()) delay(SETTLE_MS)
        if (!may()) return

        val stillOn = player.playbackState != Player.STATE_ENDED
        val nowMs = System.currentTimeMillis()
        val taste = library.taste(tauDays = 7.0)
        val lately = library.playRows(nowMs, sinceMs = nowMs - NOT_AGAIN_MS)
        val all = List(player.mediaItemCount, ::listed)
        val mood = moodOf(all, player.currentMediaItemIndex, lastHour(lately, nowMs))
        val inList = List(player.mediaItemCount) { songFrom(player.getMediaItemAt(it)) }.associateBy { it.id }
        val anchors = mood.anchors.filter { isYouTubeId(it.second) }.map { (w, id) -> w to (inList[id] ?: taste.knownSongs[id] ?: Song(id, "", "")) }
        if (anchors.isEmpty()) return

        fun going(): List<Int> = if (!redo) emptyList() else player.comingUp().let { ahead -> replaceable(ahead.map(::listed), mood.turnedDown, taste.nope).map { ahead[it] } }
        fun staying(): Set<String> = going().toSet().let { g -> (0 until player.mediaItemCount).filter { it !in g }.mapTo(HashSet()) { player.getMediaItemAt(it).mediaId } }

        val exclude = staying() + lately.map { it.trackId } // read here: the player answers only on its own thread
        val found = withContext(Dispatchers.Default) { radio.continueFrom(anchors, taste, exclude, mood.turnedDown) }
        waiting = found.isFailure
        val songs = found.getOrNull().orEmpty()
        if (songs.isEmpty() || !may()) return
        // The player may have moved on meanwhile: what goes and what fits is read again.
        val kept = staying()
        val fresh = songs.filter { it.id !in kept }
        if (fresh.isEmpty()) return
        going().sortedDescending().forEach(player::removeMediaItem)
        val ahead = player.comingUp().size
        val add = fresh.take(if (redo) (FULL - ahead).coerceAtLeast(0) else needed(ahead)).map(::mediaItemFor)
        if (player.shuffleModeEnabled) add.forEachIndexed { i, item -> player.addUpcoming(item, ahead + i) } else player.addMediaItems(add)
        // The last song ran out while these were on their way.
        if (stillOn && player.playbackState == Player.STATE_ENDED && player.playWhenReady) player.seekToNextMediaItem()
        // The screen saves the queue too, but only while it is open.
        val queue = player.comingUp().map { songFrom(player.getMediaItemAt(it)) }
        withContext(Dispatchers.IO) { library.setQueue(queue) }
    }

    private companion object {
        const val SETTLE_MS = 800L
        /** Heard this recently: not suggested again. */
        const val NOT_AGAIN_MS = 3 * 3_600_000L
    }
}
