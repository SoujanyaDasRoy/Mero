package com.mero.data

import com.mero.domain.Song
import kotlin.math.ln
import kotlin.random.Random

/*
 * What keeps Home and the mixes from showing the same thing every day (docs/superpowers/plans/
 * 2026-12-12-fresh-recommendations.md). Everything here is a pure function of the listener's own
 * history and the date: the same all day, different tomorrow, nothing sent anywhere.
 */

/** Days since the epoch in the phone's time zone: "today" for rotation. */
fun today(nowMs: Long = System.currentTimeMillis(), zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long =
    Math.floorDiv(nowMs + zone.getOffset(nowMs), 86_400_000L)

/**
 * [n] items drawn by [weight] without repeats, with a generator seeded by ([day], [slot]): the same answer
 * all day, a different one tomorrow, heavier items most days but not every day (weighted sampling by
 * Efraimidis–Spirakis keys, u^(1/w)). Items of weight 0 or less are never drawn.
 */
fun <T> dailyPick(items: List<T>, day: Long, slot: Int, n: Int, weight: (T) -> Double): List<T> {
    val random = Random(day * 1_000_003L + slot * 7_919L)
    return items
        .map { it to weight(it) }
        .filter { it.second > 0.0 }
        .map { (item, w) -> item to ln(random.nextDouble().coerceAtLeast(1e-12)) / w }
        .sortedByDescending { it.second }
        .take(n)
        .map { it.first }
}

/** How much a song shown in a mix [daysAgo] days back is held back today: 0.6 today, gone after a week. */
fun servedPenalty(daysAgo: Long?): Double =
    if (daysAgo == null || daysAgo >= SERVED_FADE_DAYS || daysAgo < 0) 0.0 else 0.6 * (1.0 - daysAgo / SERVED_FADE_DAYS.toDouble())

private const val SERVED_FADE_DAYS = 7L
private const val SERVED_KEEP_DAYS = 14L
private const val SERVED_MAX = 600

/** Songs recently put in front of the listener by a mix, kept as "id:day,id:day" in settings. */
object Served {
    fun parse(text: String): Map<String, Long> = text.split(',').mapNotNull { part ->
        val i = part.lastIndexOf(':')
        if (i <= 0) null else part.substring(i + 1).toLongOrNull()?.let { part.substring(0, i) to it }
    }.toMap()

    /** Adds [ids] as shown on [day] and forgets anything older than two weeks. */
    fun add(text: String, ids: List<String>, day: Long): String {
        val map = LinkedHashMap(parse(text))
        ids.forEach { map.remove(it); map[it] = day }
        return map.entries.filter { day - it.value < SERVED_KEEP_DAYS }.takeLast(SERVED_MAX)
            .joinToString(",") { it.key + ":" + it.value }
    }
}

/**
 * Today's "Made for you": four of the listener's top eight artists, chosen by how much they are played,
 * each starting from one of that artist's top five songs. Rotates daily; always the listener's artists.
 */
fun mixSeedsForDay(ranked: List<Song>, day: Long, count: Int = 4): List<MixSeed> {
    val music = ranked.filter { it.isYouTube }.distinctBy { it.id }
    val artists = topArtists(music, limit = 8)
    val weights = artists.withIndex().associate { (i, a) -> a to 1.0 / (1.0 + i * 0.35) }
    return dailyPick(artists, day, slot = 0, n = count) { weights.getValue(it) }.mapIndexedNotNull { i, name ->
        // A seed with a cover first: the mix tile shows it, and a blank tile looks broken.
        val all = music.filter { primaryArtist(it) == name.lowercase() }
        val theirs = all.filter { it.thumbnailUrl != null }.ifEmpty { all }.take(5)
        dailyPick(theirs, day, slot = 10 + i, n = 1) { 1.0 }.firstOrNull()?.let { MixSeed(name, it) }
    }
}

/** New to this listener: never played, and artists they already know at most about a third of the list. */
fun discoverFilter(candidates: List<Song>, playedIds: Set<String>, knownArtists: Set<String>, limit: Int = 20): List<Song> {
    val fresh = candidates.filter { it.id !in playedIds }.distinctBy { it.id }
    val (known, unknown) = fresh.partition { primaryArtist(it) in knownArtists }
    val newOnes = unknown.take(limit)
    // At most one known-artist song for every two new ones, so known stays about a third.
    val familiar = known.take(minOf(newOnes.size / 2, limit - newOnes.size).coerceAtLeast(0)).toSet()
    val kept = newOnes.toSet() + familiar
    return fresh.filter { it in kept }
}

/** Songs this listener loved (liked, or played at least three times without mostly skipping) and has not heard for a month. */
fun rediscover(stats: List<SongStats>, nowMs: Long, day: Long, limit: Int = 15): List<Song> {
    val monthAgo = nowMs - 30L * 86_400_000L
    val loved = stats.filter { s ->
        s.song.isYouTube && (s.lastPlayedAt ?: 0L) in 1..monthAgo &&
            (s.liked || (s.plays >= 3 && skipRate(s.skips, s.plays) < 0.4))
    }
    return dailyPick(loved, day, slot = 50, n = limit) { s -> 1.0 + (if (s.liked) 2.0 else 0.0) + ln(1.0 + s.plays) }.map { it.song }
}
