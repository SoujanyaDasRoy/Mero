package com.mero.data

import com.mero.domain.Song
import org.json.JSONArray
import org.json.JSONObject

/** What friends who share it play, added together by the site without names (see TasteSharing). Weights are 0 to 1. */
data class FriendsTaste(
    val songs: Map<String, Double> = emptyMap(),
    /** (song, the one heard after it, how much). */
    val pairs: List<Triple<String, String, Double>> = emptyList(),
    /** The strongest of [songs] with their names, which the site does not have. */
    val known: Map<String, Song> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("songs", JSONArray(songs.map { JSONArray(listOf(it.key, it.value)) }))
        .put("pairs", JSONArray(pairs.map { JSONArray(listOf(it.first, it.second, it.third)) }))
        .put("known", JSONArray(known.values.map { JSONArray(listOf(it.id, it.title, it.artist, it.album, it.durationSec, it.thumbnailUrl.orEmpty())) }))

    companion object {
        fun parse(text: String): FriendsTaste = runCatching {
            val o = JSONObject(text)
            FriendsTaste(
                rows(o, "songs").associate { it.getString(0) to it.getDouble(1) },
                rows(o, "pairs").map { Triple(it.getString(0), it.getString(1), it.getDouble(2)) },
                rows(o, "known").map { Song(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getInt(4), it.getString(5).ifEmpty { null }) }.associateBy { it.id },
            )
        }.getOrDefault(FriendsTaste())

        private fun rows(o: JSONObject, key: String) = o.optJSONArray(key).let { a -> (0 until (a?.length() ?: 0)).map { a!!.getJSONArray(it) } }
    }
}

private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
private const val SHARED_SONGS = 200
private const val SHARED_PAIRS = 300

/**
 * What a phone sends when "Help suggest songs to friends" is on: its most played songs and what it plays after what, as
 * video ids and weights. No times, no skips, nothing hidden, no files of its own.
 */
fun summaryOf(taste: Taste, nowMs: Long): FriendsTaste {
    fun may(id: String) = VIDEO_ID.matches(id) && id !in taste.nope
    val played = weigh(taste.log, emptyList(), nowMs).first.filter { (id, w) -> w > 0 && may(id) }
    val songs = played.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key }).take(SHARED_SONGS)
    val top = songs.firstOrNull()?.value ?: 1.0
    val pairs = followed(taste.log, nowMs).filter { (a, b, _) -> may(a) && may(b) }
        .groupingBy { it.first to it.second }.fold(0.0) { sum, p -> sum + p.third }
        .entries.sortedByDescending { it.value }.take(SHARED_PAIRS)
    return FriendsTaste(songs.associate { it.key to it.value / top }, pairs.map { Triple(it.key.first, it.key.second, strength(it.value)) })
}
