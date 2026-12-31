package com.mero.data.friends

import com.mero.data.ShareLink
import com.mero.data.sync.LoggedOut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** [since]: when a listener joined, on the site's clock; 0 when that is not said. */
data class Person(val id: Long, val name: String, val username: String?, val since: Long = 0)
data class Friend(val id: Long, val name: String, val username: String?, val sharing: Boolean, val presence: Presence?, val open: Boolean = false, val listening: Int = 0)
data class FriendsMe(val code: String, val name: String?, val username: String?, val share: Boolean, val open: Boolean = false, val control: Boolean = false, val id: Long = 0)
data class Following(val host: Person, val accepted: Boolean)

data class FriendsOverview(
    val now: Long,
    val me: FriendsMe,
    val friends: List<Friend>,
    val incoming: List<Person>,
    val outgoing: List<Person>,
    val listenAsks: List<Person>,
    val listeners: List<Person>,
    val following: Following?,
) {
    fun isLive(f: Friend) = f.presence?.let { it.playing && now - it.at < ListenAlong.STALE_AFTER_MS } == true
    val liveCount: Int get() = friends.count(::isLive)
}

/** Only the one whose music it is may do that. */
class HostOnly : Exception("Only the host can do that")

/** No account has that friend code or username. */
class UnknownFriend : Exception("No one on Mero has that username or friend link")

/** That friend keeps what they play private. */
class FriendPrivate : Exception("They keep what they play private")

class FriendSelf : Exception("That's your own friend link")

/** A friend link: https://meroapp.pages.dev/f/CODE, mero://f/CODE, or the bare 8-letter code. */
object FriendLink {
    private val CODE = Regex("^[A-Za-z0-9]{8}$")

    fun forCode(code: String) = "https://${ShareLink.SHORT_HOST}/f/$code"

    fun parse(text: String): String? {
        val t = text.trim().trimEnd('/')
        val i = t.lastIndexOf("/f/", ignoreCase = true)
        val candidate = if (i >= 0) t.substring(i + 3) else t
        return candidate.takeIf { CODE.matches(it) }
    }
}

/** The share site's friends, presence and Listen Along routes (the Windows app's FriendsApi.cs). */
class FriendsApi(private val base: String = com.mero.BuildConfig.MERO_SITE) {

    suspend fun overview(token: String): FriendsOverview = io {
        val o = JSONObject(request("GET", "/api/friends", token, null))
        val me = o.getJSONObject("me")
        val friends = o.getJSONArray("friends").let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map {
                Friend(it.getLong("id"), it.getString("name"), it.optStringOrNull("username"), it.getBoolean("sharing"), presence(it.optJSONObject("presence")), it.optBoolean("open"), it.optInt("listening"))
            }
        }
        FriendsOverview(
            o.getLong("now"),
            FriendsMe(me.getString("code"), me.optStringOrNull("name"), me.optStringOrNull("username"), me.getBoolean("share"), me.optBoolean("open"), me.optBoolean("control"), me.optLong("id")),
            friends,
            people(o.optJSONArray("incoming")),
            people(o.optJSONArray("outgoing")),
            people(o.optJSONArray("listenAsks")),
            people(o.optJSONArray("listeners")),
            o.optJSONObject("following")?.let { Following(person(it), it.getString("state") == "on") },
        )
    }

    suspend fun setMe(token: String, name: String? = null, share: Boolean? = null, open: Boolean? = null, control: Boolean? = null) = io {
        val body = JSONObject()
        if (name != null) body.put("name", name)
        if (share != null) body.put("share", share)
        if (open != null) body.put("open", open)
        if (control != null) body.put("control", control)
        request("PUT", "/api/friends/me", token, body)
        Unit
    }

    /** "Help suggest songs to friends": this phone's own, friends' added together, and nothing any more. */
    suspend fun putTaste(token: String, mine: com.mero.data.FriendsTaste) = io { request("PUT", "/api/friends/taste", token, mine.toJson().apply { remove("known") }); Unit }
    suspend fun friendsTaste(token: String) = io { com.mero.data.FriendsTaste.parse(request("GET", "/api/friends/taste", token, null)) }
    suspend fun deleteTaste(token: String) = io { request("DELETE", "/api/friends/taste", token, null); Unit }

    /** By friend link (a code) or by username; bare text tries the username first, then the same text as a code. */
    suspend fun ask(token: String, codeOrUsername: String): Boolean = io {
        val text = codeOrUsername.trim().removePrefix("@")
        val fromLink = FriendLink.parse(text)?.takeIf { '/' in text }
        val attempts = if (fromLink != null) listOf(JSONObject().put("code", fromLink))
        else listOf(JSONObject().put("username", text), JSONObject().put("code", text))
        var last: Exception? = null
        for (body in attempts) {
            try {
                return@io JSONObject(request("POST", "/api/friends", token, body)).optString("state") == "friends"
            } catch (e: UnknownFriend) {
                last = e
            }
        }
        throw last ?: UnknownFriend()
    }

    suspend fun accept(token: String, id: Long) = io { request("POST", "/api/friends/$id", token, null); Unit }
    suspend fun remove(token: String, id: Long) = io { request("DELETE", "/api/friends/$id", token, null); Unit }

    data class Told(val listeners: Int, val wants: List<Want>)

    /** Tells friends what plays here ([aloneMs]: nothing they can hear, for that long) and what comes [next]; returns how many listen, and what they ask for after [done]. */
    suspend fun putPresence(token: String, video: String, title: String, artist: String, thumb: String?, durMs: Long, posMs: Long, playing: Boolean, next: List<Queued> = emptyList(), done: Long = 0, liked: Boolean = false, aloneMs: Long? = null): Told = io {
        val body = JSONObject().put("video", video).put("title", title).put("artist", artist).put("thumb", thumb ?: JSONObject.NULL)
            .put("dur", durMs).put("pos", posMs).put("playing", playing)
            .put("next", JSONArray(next.map(::json))).put("done", done)
        if (liked) body.put("source", "liked")
        if (aloneMs != null) body.put("alone", aloneMs)
        val o = JSONObject(request("PUT", "/api/presence", token, body))
        Told(
            o.optInt("listeners"),
            objects(o.optJSONArray("wants")).map {
                val kind = it.getString("kind")
                Want(
                    it.getLong("id"), kind, person(it.getJSONObject("by")), if (kind == "add") queued(it) else null,
                    it.optStringOrNull("video"), it.optInt("to"), it.optLong("pos"),
                )
            },
        )
    }

    suspend fun askToListen(token: String, hostId: Long) = io { request("POST", "/api/listen/$hostId", token, null); Unit }
    suspend fun allowListen(token: String, followerId: Long) = io { request("POST", "/api/listen/$followerId/ok", token, null); Unit }
    suspend fun endListen(token: String, otherId: Long) = io { request("DELETE", "/api/listen/$otherId", token, null); Unit }

    /** Asks the host's player for something: "add" (with [song]), "remove", "move", "next", "previous", "pause", "play" or "seek". */
    suspend fun want(token: String, hostId: Long, kind: String, song: Queued? = null, video: String? = null, to: Int = 0, positionMs: Long = 0) = io {
        val body = (if (song != null) json(song) else JSONObject()).put("kind", kind).put("to", to).put("pos", positionMs)
        if (video != null) body.put("video", video)
        try {
            request("POST", "/api/listen/$hostId/want", token, body)
        } catch (e: FriendPrivate) {
            throw HostOnly()
        }
        Unit
    }

    data class Poll(val accepted: Boolean, val now: Long, val host: Presence?, val shared: Shared? = null)

    /** The follower's poll; null when it has ended (declined, stopped, no longer friends). */
    suspend fun poll(token: String, hostId: Long): Poll? = io {
        try {
            val o = JSONObject(request("GET", "/api/listen/$hostId", token, null))
            val now = o.getLong("now")
            val host = presence(o.optJSONObject("presence"))
            val aloneMs = if (o.isNull("alone")) null else o.optLong("alone")
            Poll(
                o.getString("state") == "on", now, host,
                Shared(
                    objects(o.optJSONArray("next")).map(::queued), people(o.optJSONArray("listeners")), o.optBoolean("control"),
                    liked = o.optString("source") == "liked", paused = host?.playing == false && aloneMs == null,
                    aloneUntil = aloneMs?.let { System.currentTimeMillis() + it - (now - (host?.at ?: now)) },
                ),
            )
        } catch (e: UnknownFriend) {
            null
        }
    }

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun request(method: String, path: String, token: String, body: JSONObject?): String {
        val conn = (URL(base + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = method
            setRequestProperty("authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("content-type", "application/json")
            }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val text = (if (code < 400) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            val err = runCatching { JSONObject(text).optString("error") }.getOrNull()
            return when {
                code in 200..299 -> text
                code == 401 -> throw LoggedOut()
                code == 404 -> throw UnknownFriend()
                code == 403 -> throw FriendPrivate()
                code == 400 && err == "self" -> throw FriendSelf()
                code == 429 -> throw IOException("Mero's share site is busy; try again in a bit")
                else -> throw IOException("Share site said $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private fun objects(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }
        private fun person(j: JSONObject) = Person(j.getLong("id"), j.getString("name"), j.optStringOrNull("username"), j.optLong("since"))
        private fun people(a: JSONArray?) = objects(a).map(::person)
        private fun queued(j: JSONObject) = Queued(
            j.getString("video"), j.optString("title"), j.optString("artist"), j.optStringOrNull("thumb"), j.optLong("dur"),
            if (j.has("by") && j.opt("by") is Number) j.getLong("by") else null,
        )
        private fun json(q: Queued) = JSONObject().put("video", q.video).put("title", q.title).put("artist", q.artist)
            .put("thumb", q.thumb ?: JSONObject.NULL).put("dur", q.durationMs).put("by", q.by ?: JSONObject.NULL)

        fun presence(p: JSONObject?): Presence? = p?.let {
            Presence(
                it.getString("video"), it.optString("title"), it.optString("artist"), it.optStringOrNull("thumb"),
                it.optLong("dur"), it.optLong("pos"), it.optBoolean("playing"), it.optLong("at"),
            )
        }

        private fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }
    }
}
