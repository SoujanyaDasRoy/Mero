package com.mero.data

import com.mero.domain.Song

/** How the suggestions would have done: of the [chosen] songs picked and heard, [hits] were in the day's top 50; [skipped] of the [suggested] ones that played were left early. */
data class Score(val hits: Int, val chosen: Int, val suggested: Int, val skipped: Int)

private const val DAY = 86_400_000L
private const val TOP = 50

/**
 * Goes back over the last [days] days: taste as it stood that morning ranks songs ([rank]), and the songs the person then
 * chose themselves are looked for among the first 50. The same measure as the Windows app's evaluate.rs. Playlists are
 * taken as they are now, since when a song was added is not kept.
 */
suspend fun replay(
    log: List<PlayRow>, likes: List<Pair<Song, Long>>, known: Map<String, Song>, playlists: List<List<String>>,
    nopes: List<Pair<String, String>>, days: Int = 28, rank: suspend (Taste, Long) -> List<Song>,
): Score {
    val end = ((log.maxOfOrNull { it.startedAtMs } ?: return Score(0, 0, 0, 0)) / DAY + 1) * DAY
    var score = Score(0, 0, 0, 0)
    for (d in days downTo 1) {
        val start = end - d * DAY
        val today = log.filter { it.startedAtMs in start until start + DAY }
        val suggested = today.filter { it.origin == "AUTO_QUEUE" || it.origin == "MIX" }
        val chosen = today.filter { it.origin == "USER_CHOSE" && it.isHeard() }.mapTo(HashSet()) { it.trackId }
        val top = if (chosen.isEmpty()) emptySet() else {
            val then = tasteOf(log.filter { it.startedAtMs < start }, likes.filter { it.second < start }.map { it.first }, known, playlists, nopes, start)
            rank(then, start).take(TOP).mapTo(HashSet()) { it.id }
        }
        score = Score(
            score.hits + chosen.count { it in top }, score.chosen + chosen.size,
            score.suggested + suggested.size, score.skipped + suggested.count { it.isSkip() },
        )
    }
    return score
}
