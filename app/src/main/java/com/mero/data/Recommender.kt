package com.mero.data

import com.mero.domain.Song
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** What the database knows about one song's place in this listener's life. */
data class SongStats(
    val song: Song,
    val liked: Boolean,
    val plays: Int,
    val lastPlayedAt: Long?,
    val skips: Int,
)

/** A song to build recommendations from, and how strongly this listener feels about it. */
data class Seed(val song: Song, val weight: Double)

private const val DAY_MS = 86_400_000.0
private const val HOUR_MS = 3_600_000.0

/**
 * How much one play says about this listener's taste (spec v2): chosen and heard past 80% = 1.0, auto-queued or a mix = 0.6;
 * left before min(30 s, 25% of the song) = -0.3 when chosen (usually a wrong tap), -1.0 otherwise; anything in between half
 * the heard weight; a restart adds 0.5; the whole halves every [halfLifeDays]. A friend's song, heard along, says nothing.
 * Same as the Windows app: docs/recommender-vectors/play-weight.json.
 */
fun playWeight(origin: String, listenedMs: Long, durationMs: Long, restarted: Boolean, ageDays: Double, halfLifeDays: Double = 30.0): Double {
    if (origin == "LISTEN_ALONG") return 0.0
    val chosen = isOwn(origin)
    val heardWeight = if (chosen) 1.0 else 0.6
    val skipLine = if (durationMs > 0) min(30_000L, durationMs / 4) else 30_000L
    val base = when {
        listenedMs < skipLine -> if (chosen) -0.3 else -1.0
        durationMs <= 0 || listenedMs * 5 >= durationMs * 4 -> heardWeight
        else -> heardWeight / 2.0
    }
    return (base + if (restarted) 0.5 else 0.0) * Math.pow(0.5, max(0.0, ageDays) / halfLifeDays)
}

/** One play as the recommender reads it: a row of play_events. */
data class PlayRow(
    val trackId: String,
    val artistKey: String,
    val startedAtMs: Long,
    val listenedMs: Long,
    val durationMs: Long,
    val origin: String,
    val restarted: Boolean,
)

/**
 * Song weights and artist affinity from plays and likes (spec v2): each play's [playWeight] at its age, plus 2.0 for a
 * like, summed per song and per artist. Likes are (song id, artist key). Same as the Windows app: taste.json.
 */
fun weigh(plays: List<PlayRow>, likes: List<Pair<String, String>>, nowMs: Long, halfLifeDays: Double = 30.0): Pair<Map<String, Double>, Map<String, Double>> {
    val songs = HashMap<String, Double>()
    val artists = HashMap<String, Double>()
    for (p in plays) {
        val w = playWeight(p.origin, p.listenedMs, p.durationMs, p.restarted, max(0L, nowMs - p.startedAtMs) / DAY_MS, halfLifeDays)
        songs.merge(p.trackId, w, Double::plus)
        artists.merge(p.artistKey, w, Double::plus)
    }
    for ((id, artist) in likes) {
        songs.merge(id, 2.0, Double::plus)
        artists.merge(artist, 2.0, Double::plus)
    }
    return songs to artists
}

/** The seeds: songs with a positive weight, heaviest first (ties by id, so both apps agree), at most two per artist, YouTube only. */
fun seedsByWeight(weights: Map<String, Double>, songs: Map<String, Song>, limit: Int): List<Seed> {
    val perArtist = HashMap<String, Int>()
    return weights.entries
        .filter { (id, w) -> w > 0 && isYouTubeIdForSeeds(id) && id in songs }
        .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
        .map { (id, w) -> Seed(songs.getValue(id), w) }
        .filter { perArtist.merge(primaryArtist(it.song), 1, Int::plus)!! <= 2 }
        .take(limit)
}

/** Never a file on a device: Android's ids carry a colon, Windows' start "local-" (both apps use the same rule). */
private fun isYouTubeIdForSeeds(id: String) = com.mero.domain.isYouTubeId(id) && !id.startsWith("local-")

/**
 * Favourite artists no radio brought (spec v2): of the 10 with the highest positive affinity (ties by name), the first [n]
 * whose key is not in [present]. Same as the Windows app: artists-missing.json.
 */
fun artistsMissing(affinity: Map<String, Double>, present: Set<String>, n: Int): List<String> =
    affinity.entries
        .filter { it.value > 0 }
        .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
        .take(10)
        .map { it.key }
        .filter { it !in present }
        .take(n)

const val MMR_LAMBDA = 0.75

/** Every credited artist, lowercased: the artist field split the way [primaryArtist] splits it. */
private fun credits(s: Song): List<String> {
    var parts = listOf(s.artist.lowercase())
    for (by in listOf(",", "&", " x ", " feat", " ft.")) parts = parts.flatMap { it.split(by) }
    return parts.map { it.trim().trimStart('.').trim() }.filter { it.isNotEmpty() }
}

/** A candidate's artist key and credits, worked out once. */
private class Who(song: Song) {
    val key = primaryArtist(song)
    val credits = credits(song)

    /** 1.0 for the same artist, 0.5 for a shared credited artist, else 0. */
    fun similarity(other: Who): Double = when {
        key == other.key -> 1.0
        credits.any { it in other.credits } -> 0.5
        else -> 0.0
    }
}

/**
 * The final order (spec v2): maximal marginal relevance, λ = 0.75, so a song close to those already picked waits; and every
 * 7th slot from the 4th goes to the best-ranked song by an artist not in [knownArtists] (exploration). [scored] is in score
 * order; ties keep it. Each candidate's closeness to the picked songs is kept up to date as songs are picked, so the cost
 * is one comparison per candidate per pick. Same as the Windows app: rerank.json.
 */
fun rerank(scored: List<Pair<Song, Double>>, knownArtists: Set<String>, len: Int): List<Song> {
    val who = scored.map { Who(it.first) }
    val left = scored.indices.toMutableList()
    val closest = DoubleArray(scored.size)
    val out = ArrayList<Song>()
    while (out.size < len && left.isNotEmpty()) {
        val slot = out.size + 1
        val explore = slot >= 4 && (slot - 4) % 7 == 0
        val newArtist = if (explore) left.indexOfFirst { who[it].key !in knownArtists }.takeIf { it >= 0 } else null
        val pick = newArtist ?: run {
            fun value(i: Int) = MMR_LAMBDA * scored[i].second - (1 - MMR_LAMBDA) * closest[i]
            var best = 0
            for (p in 1 until left.size) if (value(left[p]) > value(left[best])) best = p
            best
        }
        val chosen = left.removeAt(pick)
        for (i in left) closest[i] = maxOf(closest[i], who[i].similarity(who[chosen]))
        out += scored[chosen].first
    }
    return out
}

/** Songs two radios must share for their seeds to be one taste (spec v2). */
const val SHARED_FOR_CLUSTER = 3
const val DAILY_MIXES = 4

/**
 * The listener's favourites grouped into the few moods they listen in (spec v2): seeds whose radios share 3+ songs are one
 * group, joined through chains. Biggest first, ties by where the group's first seed sits; at most four. Same as the
 * Windows app: clusters.json.
 */
fun clusters(radios: List<Pair<Song, List<Song>>>): List<List<Song>> {
    val ids = radios.map { (_, r) -> r.mapTo(HashSet()) { it.id } }
    val parent = IntArray(radios.size) { it }
    fun root(i: Int): Int {
        var r = i
        while (parent[r] != r) r = parent[r]
        parent[i] = r
        return r
    }
    for (a in radios.indices) for (b in a + 1 until radios.size) {
        if (ids[a].count { it in ids[b] } >= SHARED_FOR_CLUSTER) {
            val ra = root(a)
            val rb = root(b)
            parent[maxOf(ra, rb)] = minOf(ra, rb)
        }
    }
    val groups = LinkedHashMap<Int, MutableList<Int>>()
    for (i in radios.indices) groups.getOrPut(root(i)) { mutableListOf() } += i
    return groups.values
        .sortedWith(compareByDescending<MutableList<Int>> { it.size }.thenBy { it.first() })
        .take(DAILY_MIXES)
        .map { g -> g.map { radios[it].first } }
}

/** A Daily Mix's two most frequent artists, as written ("Arijit Singh"), ties by which comes first. */
fun dailyMixArtists(group: List<Song>): List<String> {
    val counts = LinkedHashMap<String, Int>()
    for (s in group) {
        val end = listOf(",", "&", " x ", " feat", " ft.").map { s.artist.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: s.artist.length
        val name = s.artist.substring(0, end).trim()
        if (name.isNotEmpty()) counts.merge(name, 1, Int::plus)
    }
    return counts.entries.sortedByDescending { it.value }.take(2).map { it.key }
}

/** Each song marked "not interested" lowers its artist's affinity by 1.0 (spec v2). Nopes are (song id, artist key). */
fun nopeAffinity(affinity: Map<String, Double>, nopes: List<Pair<String, String>>): Map<String, Double> {
    val out = HashMap(affinity)
    for ((_, artist) in nopes) out.merge(artist, -1.0, Double::plus)
    return out
}

const val SESSION_SEEDS = 3
const val TASTE_SEEDS = 6
const val REDISCOVER_SEEDS = 3
private const val STALE_DAYS = 30.0

/**
 * The songs recommendations grow from, each with the weight of its radio (spec v2): up to 3 from this session (1.5), the
 * top 6 favourites (1.0), and up to 3 loved songs not heard for 30+ days (0.7). A song in two groups keeps its first.
 * YouTube only. Same as the Windows app: seeds.json.
 */
fun pickSeeds(taste: Taste, session: List<Song>, nowMs: Long): List<Pair<Double, Song>> {
    val seen = HashSet<String>()
    val out = ArrayList<Pair<Double, Song>>()
    for (s in session) {
        if (out.size == SESSION_SEEDS) break
        if (isYouTubeIdForSeeds(s.id) && seen.add(s.id)) out += 1.5 to s
    }
    for (s in taste.seeds.take(TASTE_SEEDS)) if (seen.add(s.song.id)) out += 1.0 to s.song
    fun stale(id: String) = taste.lastPlayedAt[id]?.let { (nowMs - it) / DAY_MS >= STALE_DAYS } ?: true
    taste.songWeight.entries
        .filter { (id, w) -> w > 0 && isYouTubeIdForSeeds(id) && id in taste.knownSongs && id !in seen && stale(id) }
        .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
        .take(REDISCOVER_SEEDS)
        .forEach { out += 0.7 to taste.knownSongs.getValue(it.key) }
    return out
}

/**
 * Skips as a RATE, not a count. A favourite with 50 plays and 4 skips is fine; a song
 * started twice and skipped twice is not. The +3 is a prior so one data point proves little.
 */
internal fun skipRate(skips: Number, plays: Int): Double =
    (skips.toDouble() / (plays + 3.0)).coerceIn(0.0, 1.0)

/**
 * The songs that best stand for this listener's taste right now.
 *
 * love = like (3) + 1.5 * ln(1 + completed plays). Completed plays = plays that were not skips,
 * so a song you start and abandon does not count as a favourite.
 * Freshness fades the song as it goes unheard; [tauDays] sets how fast. Use a short one
 * (about 7) for "what I'm into this week" (infinite playback), the default for Your Mix.
 * Skips scale the seed down by the skip RATE instead of subtracting 2 per skip, which used to
 * push heavily played songs out of the profile as their lifetime skips accumulated.
 */
fun tasteSeeds(
    stats: List<SongStats>,
    nowMs: Long,
    limit: Int = 6,
    perArtist: Int = 2,
    tauDays: Double = 45.0,
    floor: Double = 0.25,
): List<Seed> {
    val perArtistCount = HashMap<String, Int>()
    return stats
        .filter { it.song.isYouTube }
        .filter { it.liked || skipRate(it.skips, it.plays) < 0.5 }
        .map { s ->
            val ageDays = s.lastPlayedAt?.let { ((nowMs - it) / DAY_MS).coerceAtLeast(0.0) } ?: 90.0
            val fresh = max(floor, exp(-ageDays / tauDays))
            val completed = (s.plays - s.skips).coerceAtLeast(0)
            val love = (if (s.liked) 3.0 else 0.0) + 1.5 * ln(1.0 + completed)
            val trust = 1.0 - min(0.9, 1.5 * skipRate(s.skips, s.plays))
            Seed(s.song, love * fresh * trust)
        }
        .filter { it.weight > 0 }
        .sortedByDescending { it.weight }
        .filter { perArtistCount.merge(primaryArtist(it.song), 1, Int::plus)!! <= perArtist }
        .take(limit)
}

/**
 * Position credit for one list, 1.0 at the top, falling smoothly. Replaces 1 - index/size,
 * which depended on how long the list happened to be (position 5 of 10 scored less than
 * position 5 of 50) and went to zero at the tail. The average credit over a 25-long list is
 * about 0.47, close to the old 0.5, so the adjustments below keep their relative size.
 */
private const val RANK_K = 8.0
internal fun rankCredit(index: Int): Double = (RANK_K + 1.0) / (RANK_K + 1.0 + index)

/** How many songs that go with the one playing, or that friends play, join the candidates. */
private const val JOINING = 10

private fun strongest(of: Map<String, Double>, where: (String) -> Boolean): List<String> =
    of.entries.filter { where(it.key) }.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key }).take(JOINING).map { it.key }

/**
 * What may be suggested at all: not what the listener hid, and not a song skipped again and again and never liked. Every
 * list Mero makes, a shelf, a mood or a queue, goes through here.
 */
fun wanted(songs: List<Song>, taste: Taste): List<Song> = songs.filter { s ->
    val skips = taste.skips[s.id] ?: 0.0
    s.id !in taste.nope && (s.id in taste.likedIds || skips < 2 || skipRate(skips, taste.plays[s.id] ?: 0) < 0.4)
}

/**
 * Merges several "more like this" lists into one queue.
 *
 * Each list is YouTube's own answer for one song (what listeners of it go on to play), with a
 * weight: the song playing now counts most, the songs this listener loves count in proportion
 * to how much. A song earns score from every list it appears in, nearer the top worth more,
 * so one that sits near what is playing AND near what this listener loves rises above a song
 * that fits only one of those. Base score is in 0..1 (divided by the total weight).
 *
 * Adjustments:
 *  - liked +0.3; artist name up to +0.15 (a nudge, never decisive).
 *  - heard lately: smooth penalty that fades over hours ([recentTauHours]) instead of a flat -0.8
 *    cliff. Falls back to the flat penalty when no last-played time is known.
 *  - skips: penalty grows with the skip RATE. A song is dropped only when it is not liked, was
 *    skipped at least twice, AND the rate is high (>= 0.4), so one favourite skipped twice
 *    among many plays is not banned.
 *  - an artist you keep skipping: penalised when their skip share is high, not on a raw count.
 *  - the final order spreads artists out (rerank, maximal marginal relevance) and, in a mix, saves slots for new artists.
 */
fun blendRadios(
    radios: List<Pair<Double, List<Song>>>,
    taste: Taste,
    exclude: Set<String> = emptySet(),
    limit: Int = 40,
    nowMs: Long = System.currentTimeMillis(),
    recentTauHours: Double = 12.0,
    /** Song id to the day it was last shown in a mix; held back for a week so mixes change. */
    served: Map<String, Long> = emptyMap(),
    day: Long = today(nowMs),
    /** A mix: every 7th slot from the 4th goes to an artist this listener has never played (spec v2). */
    explore: Boolean = false,
    /** How strongly songs go with the one playing ([together]): up to +0.25, and the strongest join the candidates. */
    together: Map<String, Double> = emptyMap(),
): List<Song> {
    val total = radios.sumOf { it.first }.coerceAtLeast(1e-9)
    val songs = LinkedHashMap<String, Song>()
    val mass = HashMap<String, Double>()
    radios.forEach { (weight, list) ->
        list.forEachIndexed { index, song ->
            songs.putIfAbsent(song.id, song)
            mass.merge(song.id, weight * rankCredit(index), Double::plus)
        }
    }
    // What goes with the song playing, and what friends play, though no radio brought it.
    val joining = strongest(together) { isYouTubeIdForSeeds(it) } + strongest(taste.friends) { it !in taste.plays }
    for (id in joining) taste.knownSongs[id]?.let {
        songs.putIfAbsent(id, it)
        mass.putIfAbsent(id, 0.0)
    }
    val scored = wanted(songs.values.filter { it.id !in exclude }, taste).map { song ->
        val liked = song.id in taste.likedIds
        val rate = skipRate(taste.skips[song.id] ?: 0.0, taste.plays[song.id] ?: 0)

        val artist = primaryArtist(song)
        var score = mass.getValue(song.id) / total
        if (liked) score += 0.3
        score += 0.15 * min(1.0, (taste.artistAffinity[artist] ?: 0.0) / 3.0)
        score += 0.25 * (together[song.id] ?: 0.0) + 0.15 * (taste.friends[song.id] ?: 0.0)

        val last = taste.lastPlayedAt[song.id]
        score -= when {
            last != null -> 0.8 * exp(-((nowMs - last).coerceAtLeast(0L) / HOUR_MS) / recentTauHours)
            song.id in taste.recentIds -> 0.8
            else -> 0.0
        }

        score -= 1.2 * rate   // 1 skip, no known plays: 0.4, same as before
        score -= servedPenalty(served[song.id]?.let { day - it })

        if (!liked) {
            val aSkips = taste.artistSkips[artist] ?: 0.0
            val aLove = max(0.0, taste.artistAffinity[artist] ?: 0.0)
            val aRate = aSkips / (aSkips + aLove + 3.0)
            if (aSkips >= 3 && aRate > 0.3) score -= 0.4
        }
        song to score
    }
    // One version per song: the first-ranked of "Kesariya", "Kesariya (Lyrics)", "Kesariya (Slowed + Reverb)".
    val ranked = scored.sortedByDescending { it.second }.distinctBy { versionKey(it.first) }
    // Not a mix: every artist counts as known, so no slot is set aside for a new one.
    val known = if (explore) taste.artistAffinity.keys else ranked.mapTo(HashSet()) { primaryArtist(it.first) }
    return rerank(ranked, known, limit)
}