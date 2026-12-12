package com.mero.data.friends

import com.mero.data.sync.LoggedOut
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException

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
    var expectedSongId: String? = null

    val signedIn: Boolean get() = token() != null

    suspend fun refresh() {
        val t = token() ?: return
        try {
            _overview.value = api.overview(t)
        } catch (e: IOException) {
        } catch (e: LoggedOut) {
        } catch (e: org.json.JSONException) {
        }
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
