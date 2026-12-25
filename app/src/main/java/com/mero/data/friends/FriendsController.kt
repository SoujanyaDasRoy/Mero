package com.mero.data.friends

import com.mero.data.sync.LoggedOut
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException

/** The player, as far as listening along needs it. */
interface FollowPlayer {
    val now: MyPlayback
    fun play(host: Presence, hostName: String)
    fun seekTo(ms: Long)
    fun pause()
    fun resume()
}

/**
 * Friends state for the app: the latest overview, actions that report a sentence when they fail, and the two pieces
 * of bookkeeping the player loops need (what was last told to the site, and the song Listen Along put on, so a song
 * the person picks by hand can end it). The loops themselves live where the player is (MeroApp).
 */
class FriendsController(private val api: FriendsApi, private val token: () -> String?) {
    private val _overview = MutableStateFlow<FriendsOverview?>(null)
    val overview: StateFlow<FriendsOverview?> = _overview

    /** What was last told to the site about this phone's playback. */
    var sent: Sent? = null
    var listeners = 0
    /** The song Listen Along put on; anything else playing means the person chose. */
    private var expectedSongId: String? = null
    /** The friend this phone stopped following, until the site has heard it too. */
    private var left: Long? = null
    val leaving: Boolean get() = left != null

    val signedIn: Boolean get() = token() != null

    suspend fun refresh() {
        val t = token() ?: return
        try {
            _overview.value = withoutLeft(t, api.overview(t))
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
        return act { askToListen(it, hostId) }
    }

    /** Ends listening along, on either side. As the follower it is over here at once; the site hears it as soon as it can. */
    suspend fun stopListening(otherId: Long): String? {
        val o = _overview.value
        if (o?.following?.host?.id != otherId) return act { endListen(it, otherId) }
        left = otherId
        expectedSongId = null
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

    /** Tells the site what plays here, when [PresenceReporter] says it is time. Files on the phone and podcasts are never sent. */
    suspend fun report(video: String, title: String, artist: String, thumb: String?, durMs: Long, posMs: Long, playing: Boolean) {
        val t = token() ?: return
        if (_overview.value?.me?.share == false) return
        val now = System.currentTimeMillis()
        if (!PresenceReporter.shouldSend(sent, video, posMs, playing, now, listeners)) return
        sent = Sent(video, posMs, playing, now)
        try {
            listeners = api.putPresence(t, video, title, artist, thumb, durMs, posMs, playing)
        } catch (e: IOException) {
            sent = null
        } catch (e: LoggedOut) {
            sent = null
        } catch (e: org.json.JSONException) {
            sent = null
        }
    }

    /** Listening along: every couple of seconds, moves this player to where the friend is, until it ends. */
    suspend fun follow(host: Person, player: FollowPlayer, everyMs: Long = 2_000, loadingMs: Long = 1_500) {
        while (true) {
            if (hasLeft(host, player)) return
            val poll = poll(host.id)
            // the person may have picked a song, or pressed Stop, while the site was answering
            if (hasLeft(host, player)) return
            if (poll == null) { expectedSongId = null; refresh(); return }
            if (poll.accepted) {
                // Already on the friend's song: from here a different one is the person's own choice.
                if (poll.host != null && player.now.songId == poll.host.video) expectedSongId = poll.host.video
                val step = ListenAlong.next(poll.host, poll.now, player.now)
                when (step.action) {
                    ListenAction.Play -> poll.host?.let { h ->
                        expectedSongId = h.video
                        player.play(h, host.name)
                        delay(loadingMs)
                        if (hasLeft(host, player)) return
                        player.seekTo(step.positionMs + loadingMs)
                        if (!step.playing) player.pause()
                    }
                    ListenAction.Seek -> player.seekTo(step.positionMs)
                    ListenAction.Pause, ListenAction.HostGone -> player.pause()
                    ListenAction.Resume -> player.resume()
                    ListenAction.None -> Unit
                }
            }
            delay(everyMs)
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
}
