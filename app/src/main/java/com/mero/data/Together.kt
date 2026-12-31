package com.mero.data

import kotlin.math.max

/** Two songs started within this of each other were heard together. */
private const val TOGETHER_MS = 30 * 60_000L

/** Left in its first half minute, once it had played a second (before that it was still loading). A friend's song is theirs to skip. */
internal fun PlayRow.isSkip() = origin != "LISTEN_ALONG" && listenedMs in 1_000L until 30_000L && durationMs > 35_000L

/** Past 80%. */
internal fun PlayRow.isHeard() = durationMs > 0 && listenedMs * 5 >= durationMs * 4

/** Picked by the person rather than by Mero or by a friend. */
internal fun isOwn(origin: String) = origin != "AUTO_QUEUE" && origin != "MIX" && origin != "LISTEN_ALONG"

private fun PlayRow.faded(nowMs: Long) = Math.pow(0.5, max(0L, nowMs - startedAtMs) / 86_400_000.0 / 30.0)

/** Early skips per song and per artist, each halving in weight every 30 days. Same as the Windows app: skip-decay.json. */
fun fadedSkips(plays: List<PlayRow>, nowMs: Long): Pair<Map<String, Double>, Map<String, Double>> {
    val songs = HashMap<String, Double>()
    val artists = HashMap<String, Double>()
    for (p in plays) if (p.isSkip()) {
        songs.merge(p.trackId, p.faded(nowMs), Double::plus)
        artists.merge(p.artistKey, p.faded(nowMs), Double::plus)
    }
    return songs to artists
}

/**
 * What the last hour was about: songs whose latest play was not left early, own picks before suggestions, newest first.
 * Same as the Windows app: session.json.
 */
fun sessionOf(plays: List<PlayRow>, nowMs: Long): List<String> = lastHour(plays, nowMs)
    .distinctBy { it.trackId }
    .filter { playWeight(it.origin, it.listenedMs, it.durationMs, it.restarted, 0.0) > 0 }
    .sortedBy { !isOwn(it.origin) } // stable: newest first within each
    .map { it.trackId }

/** The plays of the last hour, newest first. */
internal fun lastHour(plays: List<PlayRow>, nowMs: Long): List<PlayRow> =
    plays.filter { nowMs - it.startedAtMs in 0..3_600_000L }.sortedByDescending { it.startedAtMs }

/** Songs heard one right after the other, within half an hour: (first, second), with how much that counts now. */
internal fun followed(plays: List<PlayRow>, nowMs: Long): List<Triple<String, String, Double>> =
    plays.filter { it.origin != "LISTEN_ALONG" && it.isHeard() }.sortedBy { it.startedAtMs }.zipWithNext()
        .filter { (a, b) -> a.trackId != b.trackId && b.startedAtMs - a.startedAtMs <= TOGETHER_MS }
        .map { (a, b) -> Triple(a.trackId, b.trackId, b.faded(nowMs)) }

internal fun strength(sum: Double) = sum / (sum + 2)

/**
 * How strongly each song goes with [of], 0 to 1: heard right after it, within half an hour, counts 1.0, halving every 30
 * days; kept in the same playlist (200 songs at most) counts 0.5. Same as the Windows app: together.json.
 */
fun together(of: String, plays: List<PlayRow>, playlists: List<List<String>>, nowMs: Long): Map<String, Double> {
    val sum = HashMap<String, Double>()
    for ((a, b, w) in followed(plays, nowMs)) if (a == of) sum.merge(b, w, Double::plus)
    for (list in playlists) if (list.size <= 200 && of in list) list.toSet().forEach { if (it != of) sum.merge(it, 0.5, Double::plus) }
    return sum.mapValues { strength(it.value) }
}

/** What goes with [id] for this listener, and at half strength for the friends who share theirs. */
fun Taste.goesWith(id: String, nowMs: Long = System.currentTimeMillis()): Map<String, Double> {
    val out = HashMap(together(id, log, playlists, nowMs))
    for ((a, b, w) in friendPairs) if (a == id) out.merge(b, w / 2, ::maxOf)
    return out
}

/**
 * Songs kept in playlists as taste: 0.5 each, once, and at most 3.0 for one artist, so a big import cannot drown real
 * listening. [kept] are (song id, artist key). Same as the Windows app: kept.json.
 */
fun weighKept(songs: Map<String, Double>, artists: Map<String, Double>, kept: List<Pair<String, String>>): Pair<Map<String, Double>, Map<String, Double>> {
    val outSongs = HashMap(songs)
    val outArtists = HashMap(artists)
    val given = HashMap<String, Double>()
    for ((id, artist) in kept.distinctBy { it.first }) {
        if ((given[artist] ?: 0.0) >= 3.0) continue
        given.merge(artist, 0.5, Double::plus)
        outSongs.merge(id, 0.5, Double::plus)
        outArtists.merge(artist, 0.5, Double::plus)
    }
    return outSongs to outArtists
}
