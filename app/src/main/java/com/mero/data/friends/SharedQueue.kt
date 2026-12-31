package com.mero.data.friends

import com.mero.domain.Song

/** A song on its way while people listen together; [by] is the friend who added it, or null for the host's own. */
data class Queued(val video: String, val title: String, val artist: String, val thumb: String?, val durationMs: Long, val by: Long?) {
    fun song() = Song(id = video, title = title, artist = artist, durationSec = (durationMs / 1000).toInt(), thumbnailUrl = thumb)

    companion object {
        fun of(song: Song, by: Long? = null) = Queued(song.id, song.title, song.artist, song.thumbnailUrl, song.durationSec * 1000L, by)
    }
}

/** What a listening friend asks of the host's player (docs/share-site/cloudflare/functions/api/listen/[id]/want.js). */
data class Want(
    val id: Long,
    val kind: String,
    val by: Person,
    val song: Queued? = null,
    val video: String? = null,
    val to: Int = 0,
    val positionMs: Long = 0,
)

/**
 * What the friend followed plays next ([liked]: from their liked songs), who else listens, and whether listeners may
 * control it. [paused] by them, or, until [aloneUntil] on this phone's clock, playing a file only they have.
 */
data class Shared(
    val next: List<Queued>, val others: List<Person>, val control: Boolean,
    val liked: Boolean = false, val paused: Boolean = false, val aloneUntil: Long? = null,
)

/** Listening along that is over without this person having left: with whom, and how many of their songs were heard. */
data class Ended(val host: Person, val songs: Int)

/** Something friends did that is worth a word. */
sealed interface FriendNews {
    data class Joined(val who: Person) : FriendNews
    data class Left(val who: Person) : FriendNews
    data class Started(val who: Friend) : FriendNews
    data class Asks(val who: Person) : FriendNews
    data class Added(val who: Person, val song: Queued) : FriendNews
}

/** How many of the songs coming up a friend's new song waits behind: the friends' songs already next, never the host's own list. */
fun friendSpot(upcoming: List<String>, added: Set<String>): Int = upcoming.takeWhile { it in added }.size

/** The site has checked this too, but the host may have switched control off since, and only the host knows who added what. */
fun allowed(want: Want, added: Map<String, Person>, control: Boolean): Boolean = when (want.kind) {
    "add" -> true
    "remove" -> control || added[want.video]?.id == want.by.id
    else -> control
}

/** Who has joined, left or asked since the last look. Whoever listens already at the first look is not news; a question always is. */
class Arrivals {
    private var listening: List<Person>? = null
    private var asking = emptySet<Long>()

    /** [removed]: whom this person put out themselves, which is no news to them. */
    fun look(o: FriendsOverview, removed: Set<Long> = emptySet()): List<FriendNews> {
        val news = o.listenAsks.filter { it.id !in asking }.map(FriendNews::Asks) +
            // someone who was let in by hand is no surprise
            o.listeners.filter { p -> listening?.let { was -> was.none { it.id == p.id } } == true && p.id !in asking }.map(FriendNews::Joined) +
            listening.orEmpty().filter { p -> p.id !in removed && o.listeners.none { it.id == p.id } }.map(FriendNews::Left)
        listening = o.listeners
        asking = o.listenAsks.map { it.id }.toSet()
        return news
    }
}
