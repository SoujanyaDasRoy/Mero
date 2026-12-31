package com.mero.data.friends

import com.mero.data.sync.LoggedOut
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.math.abs

/** The player, as far as listening along needs it. */
interface FollowPlayer {
    val now: MyPlayback
    fun play(host: Presence, positionMs: Long)
    /** The friend's song is already on here: what this person had lined up after it is put aside. */
    fun keepOnlyThis() {}
    fun seekTo(ms: Long)
    fun pause()
    fun resume()
}

/**
 * Friends state for the app: the latest overview, actions that report a sentence when they fail, and the two pieces
 * of bookkeeping the player loops need (what was last told to the site, and the song Listen Along put on, so a song
 * the person picks by hand can end it). The loops themselves live where the player is (playback/ListeningTogether).
 */
class FriendsController(private val api: FriendsApi, private val token: () -> String?) {
    private val _overview = MutableStateFlow<FriendsOverview?>(null)
    val overview: StateFlow<FriendsOverview?> = _overview

    private val _shared = MutableStateFlow<Shared?>(null)
    /** While following: what comes next there, who else listens, and whether this phone may control it. */
    val shared: StateFlow<Shared?> = _shared

    /** While following: the site can't be reached, so where the friend is now is not known. */
    val lost = MutableStateFlow(false)
    /** The friend ended it, until the person has been told. */
    val ended = MutableStateFlow<Ended?>(null)
    /** The queue this person had before listening along is kept, and [Want] "mine" in [edits] brings it back. */
    val ownKept = MutableStateFlow(false)
    /** The friend's songs heard so far. */
    private val heard = HashSet<String>()
    /** The queue here was started from the liked songs. */
    @Volatile var liked = false
    /** Whom this person put out themselves. */
    val removed: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** While hosting: what plays next here, in the order it will play. */
    val upNext = MutableStateFlow<List<Queued>>(emptyList())
    /** Songs friends put in this phone's queue, and who. */
    val addedBy = MutableStateFlow<Map<String, Person>>(emptyMap())

    /** Friends joining, asking and adding songs, for whichever of the screen and the notifications is in sight. */
    val news = MutableSharedFlow<FriendNews>(extraBufferCapacity = 16)
    /** Changes the host makes to the shared queue from the screen or a notification, for the player to carry out. */
    val edits = MutableSharedFlow<Want>(extraBufferCapacity = 16)

    /** What was last told to the site about this phone's playback. */
    var sent: Sent? = null
    var listeners = 0
    /** The song Listen Along put on; anything else playing means the person chose. */
    private var expectedSongId: String? = null
    /** The pause here is the friend's (or nothing of theirs has been put on yet), not one this person pressed. */
    private var wePaused = true
    /** The friend this phone stopped following, until the site has heard it too. */
    private var left: Long? = null
    val leaving: Boolean get() = left != null

    val signedIn: Boolean get() = token() != null

    suspend fun refresh() {
        val t = token() ?: return
        try {
            val o = withoutLeft(t, api.overview(t))
            listeners = o.listeners.size
            if (o.following?.accepted != true) _shared.value = null
            val before = _overview.value?.following
            _overview.value = o
            if (before?.accepted == true && o.following == null) ended.value = Ended(before.host, heard.size)
        } catch (e: IOException) {
        } catch (e: LoggedOut) {
        } catch (e: org.json.JSONException) {
        }
    }

    /** The site can lag behind a person who left, or have missed it: it is told again, and never brings the friend back. */
    private suspend fun withoutLeft(token: String, o: FriendsOverview): FriendsOverview {
        val gone = left
        if (gone == null || o.following?.host?.id != gone) {
            left = null
            return o
        }
        try {
            api.endListen(token, gone)
        } catch (e: IOException) {
        } catch (e: LoggedOut) {
        }
        return o.copy(following = null)
    }

    suspend fun listenAlong(hostId: Long): String? {
        left = null
        expectedSongId = null
        wePaused = true
        heard.clear()
        ended.value = null
        lost.value = false
        return act { askToListen(it, hostId) }
    }

    /** Ends listening along, on either side. As the follower it is over here at once; the site hears it as soon as it can. */
    suspend fun stopListening(otherId: Long): String? {
        val o = _overview.value
        if (o?.following?.host?.id != otherId) {
            removed += otherId
            return act { endListen(it, otherId) }
        }
        left = otherId
        expectedSongId = null
        _shared.value = null
        _overview.value = o.copy(following = null)
        refresh()
        return null
    }

    /** Runs an action against the site, then refreshes; returns what to tell the person, or null when it worked. */
    suspend fun act(action: suspend FriendsApi.(String) -> Unit): String? {
        val t = token() ?: return "Turn on Mero ID to add friends."
        return try {
            api.action(t)
            refresh()
            null
        } catch (e: UnknownFriend) {
            "No one on Mero has that username or friend link."
        } catch (e: FriendPrivate) {
            "They keep what they play private, so there's nothing to listen along to."
        } catch (e: HostOnly) {
            "Only ${_overview.value?.following?.host?.name ?: "the host"} can do that."
        } catch (e: FriendSelf) {
            "That's your own friend link."
        } catch (e: LoggedOut) {
            "This phone was logged out of its Mero ID."
        } catch (e: IOException) {
            "Couldn't reach Mero. Check your connection."
        } catch (e: org.json.JSONException) {
            "Mero's friends service isn't answering right now."
        }
    }

    /** Asks the friend followed for something; what to tell the person when it fails, or null. */
    suspend fun want(kind: String, song: Queued? = null, video: String? = null, to: Int = 0, positionMs: Long = 0): String? {
        val host = _overview.value?.following?.takeIf { it.accepted }?.host ?: return "You're not listening with anyone now."
        return act { want(it, host.id, kind, song, video, to, positionMs) }
    }

    /** The highest want carried out: the site gives each again until it hears this. */
    private var done = 0L

    /**
     * Tells the site what plays here, when [PresenceReporter] says it is time or [force] does, and returns what listening
     * friends ask of this player. Files on the phone and podcasts are never sent.
     */
    suspend fun report(video: String, title: String, artist: String, thumb: String?, durMs: Long, posMs: Long, playing: Boolean, next: List<Queued>, force: Boolean, aloneMs: Long? = null): List<Want> {
        val t = token() ?: return emptyList()
        if (_overview.value?.me?.share == false) return emptyList()
        val now = System.currentTimeMillis()
        if (!PresenceReporter.shouldSend(sent, video, posMs, playing, now, listeners, next) && !force) return emptyList()
        sent = Sent(video, posMs, playing, now, next)
        try {
            val told = api.putPresence(t, video, title, artist, thumb, durMs, posMs, playing, if (listeners > 0) next else emptyList(), done, liked, aloneMs)
            listeners = told.listeners
            val new = told.wants.filter { it.id > done }
            done = maxOf(done, new.maxOfOrNull { it.id } ?: 0)
            return new
        } catch (e: IOException) {
            sent = null
        } catch (e: LoggedOut) {
            sent = null
        } catch (e: org.json.JSONException) {
            sent = null
        }
        return emptyList()
    }

    /** Woken when the friend followed did something: the next look happens now. */
    val hostMoved = Channel<Unit>(Channel.CONFLATED)

    /**
     * Listening along: moves this player to where the friend is, until it ends. Looks again when [hostMoved] says so, and
     * every [everyMs] in case that was missed. A pause here is this person's own: nothing starts again until they press play.
     */
    suspend fun follow(host: Person, player: FollowPlayer, everyMs: () -> Long = { 2_000 }) {
        var misses = 0
        while (true) {
            if (hasLeft(host, player)) return
            val poll = poll(host.id)
            // the person may have picked a song, or pressed Stop, while the site was answering
            if (hasLeft(host, player)) return
            if (poll == null) { expectedSongId = null; _shared.value = null; refresh(); return }
            misses = if (poll.now == 0L) misses + 1 else 0
            lost.value = misses >= 2 // one is a hiccup
            if (poll.accepted) {
                poll.shared?.let { _shared.value = it }
                // Already on the friend's song: from here a different one is the person's own choice.
                if (poll.host != null && player.now.songId == poll.host.video) {
                    if (expectedSongId != poll.host.video) player.keepOnlyThis()
                    expectedSongId = poll.host.video
                    heard += poll.host.video
                }
                if (player.now.playing) wePaused = false
                val step = if (!player.now.playing && !wePaused) ListenStep(ListenAction.None) else ListenAlong.next(poll.host, poll.now, player.now)
                when (step.action) {
                    ListenAction.Play -> poll.host?.let { h ->
                        expectedSongId = h.video
                        heard += h.video
                        val since = System.nanoTime()
                        player.play(h, step.positionMs)
                        wePaused = !step.playing
                        if (!step.playing) {
                            player.pause()
                        } else {
                            // Finding the song took a moment, and the friend's went on meanwhile.
                            withTimeoutOrNull(LONGEST_LOAD_MS) { while (player.now.loading) delay(50) }
                            if (hasLeft(host, player)) return
                            val spot = step.positionMs + (System.nanoTime() - since) / 1_000_000
                            if (abs(spot - player.now.positionMs) > CLOSE_MS && (h.durationMs <= 0 || spot < h.durationMs)) player.seekTo(spot)
                        }
                    }
                    ListenAction.Seek -> if (!player.now.loading) player.seekTo(step.positionMs)
                    ListenAction.Pause, ListenAction.HostGone -> { wePaused = true; player.pause() }
                    ListenAction.Resume -> { wePaused = false; player.resume() }
                    ListenAction.None -> Unit
                }
            }
            withTimeoutOrNull(everyMs()) { hostMoved.receive() }
        }
    }

    private suspend fun hasLeft(host: Person, player: FollowPlayer): Boolean {
        songChanged(player.now.songId)
        return _overview.value?.following?.host?.id != host.id
    }

    /** A song picked by hand while listening along ends it. Call when the song playing here changes. */
    suspend fun songChanged(songId: String?) {
        val f = _overview.value?.following ?: return
        val expected = expectedSongId ?: return
        if (f.accepted && songId != null && songId != expected) stopListening(f.host.id)
    }

    /** The follower's poll, or null when listening along has ended. */
    suspend fun poll(hostId: Long): FriendsApi.Poll? {
        val t = token() ?: return null
        return try {
            api.poll(t, hostId)
        } catch (e: IOException) {
            FriendsApi.Poll(false, 0, null) // a hiccup is not an ending
        } catch (e: org.json.JSONException) {
            FriendsApi.Poll(false, 0, null)
        } catch (e: LoggedOut) {
            null
        }
    }

    private companion object {
        const val LONGEST_LOAD_MS = 20_000L
        /** Closer than this is not worth the gap a seek makes. */
        const val CLOSE_MS = 700L
    }
}
