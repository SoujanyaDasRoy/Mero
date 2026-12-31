package com.mero.data

import com.mero.domain.Song
import kotlin.math.min

/**
 * What this phone knows about what its listener likes. Built only from what
 * happened on this phone: likes, plays and skips. There is no account and
 * nothing leaves the device (CLAUDE.md constraint 1).
 */
data class Taste(
    val likedIds: Set<String> = emptySet(),
    /** Primary artist (lowercase) to the sum of their songs' decayed play weights and likes (spec v2); negative when skipped. */
    val artistAffinity: Map<String, Double> = emptyMap(),
    /** Song id to its decayed play weights plus 2.0 for a like: what seeds are chosen by. */
    val songWeight: Map<String, Double> = emptyMap(),
    /** The songs behind [songWeight], by id: where rediscover seeds come from. */
    val knownSongs: Map<String, Song> = emptyMap(),
    /** What the last hour was about ([sessionOf]): own picks first, nothing skipped. */
    val session: List<Song> = emptyList(),
    /** Songs the listener hid: "Not interested" for good, "Not now" for 30 days. */
    val nope: Set<String> = emptySet(),
    /** Heard lately; worth hearing again, just not straight away. */
    val recentIds: Set<String> = emptySet(),
    /** Song id to times skipped in its first seconds, each counting less as it ages ([fadedSkips]). */
    val skips: Map<String, Double> = emptyMap(),
    /** Primary artist (lowercase) to total skips of their songs, fading the same way. */
    val artistSkips: Map<String, Double> = emptyMap(),
    /** The listening log and the song ids of each playlist: what goes with what ([together]). */
    val log: List<PlayRow> = emptyList(),
    val playlists: List<List<String>> = emptyList(),
    /** What friends who share it play, added up without names: song id to 0..1, and what they play after what. */
    val friends: Map<String, Double> = emptyMap(),
    val friendPairs: List<Triple<String, String, Double>> = emptyList(),
    /** The songs that best stand for this taste: what recommendations grow from. */
    val seeds: List<Seed> = emptyList(),
    /** Song id to times it was started, skipped ones included (SongEntity.playCount). */
    val plays: Map<String, Int> = emptyMap(),
    /** Song id to when it last started, in epoch milliseconds. */
    val lastPlayedAt: Map<String, Long> = emptyMap(),
) {
    companion object {
        val None = Taste()
    }
}

/**
 * Taste as it was at [nowMs], from the listening log, the likes and the playlists. Nothing here touches the database, so a
 * past day can be looked at again (Replay.kt). Plays halve every [tauDays], 30 at most: endless play asks for a week.
 */
fun tasteOf(
    log: List<PlayRow>, liked: List<Song>, known: Map<String, Song>, playlists: List<List<String>>, nopes: List<Pair<String, String>>,
    nowMs: Long, tauDays: Double = 30.0, seedLimit: Int = 6,
): Taste {
    val (played, playedArtists) = weigh(log, liked.map { it.id to primaryArtist(it) }, nowMs, min(30.0, tauDays))
    val (songs, artists) = weighKept(played, playedArtists, playlists.flatten().mapNotNull { known[it] }.map { it.id to primaryArtist(it) })
    val (skips, artistSkips) = fadedSkips(log, nowMs)
    val newestFirst = log.sortedByDescending { it.startedAtMs }
    return Taste(
        likedIds = liked.mapTo(HashSet()) { it.id },
        artistAffinity = nopeAffinity(artists, nopes),
        songWeight = songs,
        knownSongs = known,
        session = sessionOf(log, nowMs).mapNotNull { known[it] },
        nope = nopes.mapTo(HashSet()) { it.first },
        recentIds = newestFirst.map { it.trackId }.distinct().take(RECENT_WINDOW).toSet(),
        skips = skips,
        artistSkips = artistSkips,
        log = log,
        playlists = playlists,
        seeds = seedsByWeight(songs - nopes.map { it.first }.toSet(), known, seedLimit),
        plays = log.groupingBy { it.trackId }.eachCount(),
        lastPlayedAt = newestFirst.asReversed().associate { it.trackId to it.startedAtMs },
    )
}

/** Songs heard this recently are kept back from the queue for a while. */
internal const val RECENT_WINDOW = 25

/** The id new code uses for an artist: there is no artist id on Song, so it is the name. */
fun artistKey(song: Song): String = primaryArtist(song)

/** The artist a song is filed under: the first credited, lowercased. */
internal fun primaryArtist(song: Song): String =
    song.artist.split(",", "&", " x ", " feat", " ft.").first().trim().lowercase()

/**
 * YouTube's similar songs, reordered for this listener.
 *
 * YouTube's order is the base: it knows what sounds alike. On top of it,
 * liked songs and liked or much-played artists come forward, songs heard
 * lately go back, and skipped songs and artists sink. A song skipped twice
 * and never liked is dropped. Then no artist gets more than two in a row.
 */
fun rankForTaste(candidates: List<Song>, taste: Taste): List<Song> {
    val n = candidates.size.coerceAtLeast(1)
    val scored = wanted(candidates, taste).mapIndexed { index, song ->
        val liked = song.id in taste.likedIds
        val skips = taste.skips[song.id] ?: 0.0
        val artist = primaryArtist(song)
        // Half weight: everything here is already similar, so YouTube's order
        // breaks ties between songs this listener feels the same about. At
        // full weight a liked song near the end of the list could never
        // come forward.
        var score = 0.5 * (1.0 - index.toDouble() / n)
        if (liked) score += 0.6
        score += 0.5 * min(1.0, (taste.artistAffinity[artist] ?: 0.0) / 3.0)
        if (song.id in taste.recentIds) score -= 0.8
        score -= 0.4 * skips
        if (!liked && (taste.artistSkips[artist] ?: 0.0) >= 3) score -= 0.5
        song to score
    }
    val ordered = scored.sortedByDescending { it.second }.map { it.first }.toMutableList()
    return spreadArtists(ordered)
}

/** Moves a third song in a row by one artist behind the next different one. */
internal fun spreadArtists(songs: MutableList<Song>): List<Song> {
    val out = ArrayList<Song>(songs.size)
    val waiting = ArrayDeque(songs)
    while (waiting.isNotEmpty()) {
        val runOfTwo = out.size >= 2 && primaryArtist(out[out.size - 1]) == primaryArtist(out[out.size - 2])
        val pick = if (runOfTwo) {
            val last = primaryArtist(out.last())
            waiting.firstOrNull { primaryArtist(it) != last } ?: waiting.first()
        } else {
            waiting.first()
        }
        waiting.remove(pick)
        out += pick
    }
    return out
}
