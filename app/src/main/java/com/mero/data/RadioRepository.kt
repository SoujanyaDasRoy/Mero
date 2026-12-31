package com.mero.data

import com.mero.domain.Origin
import com.mero.domain.Song
import com.zionhuang.innertube.YouTube
import com.zionhuang.innertube.models.WatchEndpoint
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

/**
 * "What plays after this": YouTube Music's own radio for a track, fetched
 * anonymously through the watch-next endpoint, then blended with this
 * listener's taste (see [blendRadios]).
 *
 * Mero never signs in (CLAUDE.md constraint 1), so there is no account history
 * to build a profile from. The profile is built on the phone from likes, plays
 * and skips; it is applied by asking YouTube for the radios of the songs the
 * listener loves as well as the one playing, and keeping what they agree on.
 */
class RadioRepository(private val useV2: () -> Boolean = { true }) {

    private val cache = ConcurrentHashMap<String, Pair<Long, List<Song>>>()

    /** YouTube's similar songs for one track, kept a while: refills and mixes ask for the same ones. */
    private suspend fun raw(videoId: String): List<Song> {
        val now = System.currentTimeMillis()
        cache[videoId]?.takeIf { now - it.first < CACHE_MS }?.let { return it.second }
        val songs = askYouTube { YouTube.next(WatchEndpoint(videoId = videoId)) }.getOrThrow()
            .items
            .filter { it.id.isNotBlank() && it.id != videoId }
            .map { it.toDomain() }
            // YouTube's list continues into its automix, which repeats songs.
            .distinctBy { it.id }
        cache[videoId] = now to songs
        return songs
    }

    private fun blend(
        radios: List<Pair<Double, List<Song>>>,
        taste: Taste,
        exclude: Set<String>,
        served: Map<String, Long> = emptyMap(),
        explore: Boolean = false,
        together: Map<String, Double> = emptyMap(),
    ): List<Song> =
        if (useV2()) blendRadios(radios, taste, exclude, served = served, explore = explore, together = together) else blendRadiosLegacy(radios, taste, exclude)

    /** YouTube's similar songs for one track, unranked (Discover builds its own list from these). */
    suspend fun similar(videoId: String): List<Song> =
        if (!com.mero.domain.isYouTubeId(videoId)) emptyList() else runCatchingCancellable { raw(videoId) }.getOrDefault(emptyList())

    /** The radios of the seeds, each at its seed's weight (spec v2). A radio that cannot be fetched is left out. */
    private suspend fun seedRadios(seeds: List<Pair<Double, Song>>): List<Pair<Double, List<Song>>> = coroutineScope {
        seeds.map { (w, song) -> async { runCatchingCancellable { raw(song.id) }.getOrNull()?.let { w to it } } }.awaitAll().filterNotNull()
    }

    /** Today's Daily Mixes (spec v2): the favourites grouped by how much their radios overlap, up to four. */
    suspend fun dailyMixes(taste: Taste): List<MixSeed> = if (!useV2()) emptyList() else coroutineScope {
        val pairs = taste.seeds.map { s -> async { runCatchingCancellable { raw(s.song.id) }.getOrNull()?.let { s.song to it } } }.awaitAll().filterNotNull()
        clusters(pairs).mapIndexed { i, group -> MixSeed("Daily Mix ${i + 1}", group.first(), group, dailyMixArtists(group)) }
    }

    /** The songs of one Daily Mix: its seeds' radios, blended for this listener, with slots kept for new artists. */
    suspend fun playDaily(seeds: List<Song>, taste: Taste, served: Map<String, Long> = emptyMap()): Result<List<Song>> = runCatchingCancellable {
        blend(seedRadios(seeds.map { 1.0 to it }), taste, emptySet(), served, explore = true).map { it.copy(origin = Origin.MIX) }
    }

    /** An artist's top songs, found by name; null on any failure. */
    private suspend fun topSongs(name: String): List<Song>? = runCatchingCancellable {
        val hit = askYouTube { YouTube.search(name, YouTube.SearchFilter.FILTER_ARTIST) }.getOrThrow().items
            .firstNotNullOfOrNull { it as? com.zionhuang.innertube.models.ArtistItem } ?: return@runCatchingCancellable null
        askYouTube { YouTube.artist(hit.id) }.getOrThrow().sections
            .flatMap { it.items }
            .mapNotNull { (it as? com.zionhuang.innertube.models.SongItem)?.toDomain() }
            .distinctBy { it.id }
            .takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** Radios of the listener's own favourites, weights scaled so the strongest is 1. */
    private suspend fun tasteRadios(seeds: List<Seed>): List<Pair<Double, List<Song>>> = coroutineScope {
        val top = seeds.maxOfOrNull { it.weight } ?: return@coroutineScope emptyList()
        seeds.map { seed ->
            async { runCatchingCancellable { raw(seed.song.id) }.getOrNull()?.let { seed.weight / top to it } }
        }.awaitAll().filterNotNull()
    }

    /**
     * Tracks to continue with after [videoId], excluding the seed itself: songs
     * like it, pulled toward what [taste] loves.
     */
    suspend fun radioFor(videoId: String, taste: Taste = Taste.None, served: Map<String, Long> = emptyMap()): Result<List<Song>> = runCatchingCancellable {
        // YouTube has no "more like this" for a podcast episode or a file on
        // the phone. An empty answer lets infinite playback simply stop there.
        if (!com.mero.domain.isYouTubeId(videoId)) return@runCatchingCancellable emptyList()
        val song = taste.knownSongs[videoId] ?: Song(videoId, "", "")
        if (useV2()) return@runCatchingCancellable from(listOf(1.0 to song), taste, setOf(videoId), served)
        val others = tasteRadios(taste.seeds.filter { it.song.id != videoId }.take(OTHER_SEEDS))
        blend(listOf(CURRENT_WEIGHT to raw(videoId)) + others, taste, setOf(videoId), served).map { it.copy(origin = Origin.AUTO_QUEUE) }
    }

    /** What comes next in endless play: songs like the [anchors] together (see QueueKeeper), without [exclude] and without the artists [not] wanted now. */
    suspend fun continueFrom(anchors: List<Pair<Double, Song>>, taste: Taste, exclude: Set<String>, not: Set<String>): Result<List<Song>> =
        if (useV2()) runCatchingCancellable { from(anchors, taste, exclude, not = not) }
        else radioFor(anchors.first().second.id, taste).map { l -> l.filter { it.id !in exclude } }

    /**
     * Spec v2: the anchors' radios, and at most as much again from this session, the favourites and loved songs unheard for a
     * while. Each song says why it is there. Fails when none of the anchors has a radio to give.
     */
    private suspend fun from(anchors: List<Pair<Double, Song>>, taste: Taste, exclude: Set<String>, served: Map<String, Long> = emptyMap(), not: Set<String> = emptySet()): List<Song> = coroutineScope {
        val ids = anchors.mapTo(HashSet()) { it.second.id }
        val seeds = pickSeeds(taste, taste.session, System.currentTimeMillis()).filter { it.second.id !in ids }
        val near = anchors.map { (w, s) -> async { runCatchingCancellable { raw(s.id) }.map { Triple(w * CURRENT_WEIGHT / anchors.sumOf { a -> a.first }, s, it) } } }
        val far = seedRadios(seeds.scaledTo(CURRENT_WEIGHT))
        val got = near.awaitAll().let { all -> all.mapNotNull { it.getOrNull() }.ifEmpty { throw all.first().exceptionOrNull()!! } }
        val goes = anchors.map { (w, s) -> s to taste.goesWith(s.id).mapValues { it.value * w } }
        val together = HashMap<String, Double>().apply { goes.forEach { (_, m) -> m.forEach { (id, v) -> merge(id, v, ::maxOf) } } }
        blend(got.map { it.first to it.third } + far, taste, exclude + ids, served, together = together)
            .filter { primaryArtist(it) !in not }
            .map { s -> s.copy(origin = Origin.AUTO_QUEUE, why = why(s, goes, got, taste)) }
    }

    /** In a line, for the queue; null when there is nothing good to say. */
    private fun why(song: Song, goes: List<Pair<Song, Map<String, Double>>>, near: List<Triple<Double, Song, List<Song>>>, taste: Taste): String? {
        fun name(s: Song) = s.title.substringBefore(" (").takeIf { it.isNotBlank() }
        goes.filter { (it.second[song.id] ?: 0.0) >= OFTEN }.maxByOrNull { it.second.getValue(song.id) }?.let { name(it.first) }?.let { return "Often after $it" }
        if ((taste.friends[song.id] ?: 0.0) >= POPULAR && song.id !in taste.plays) return "Popular with your friends"
        return near.filter { n -> n.third.any { it.id == song.id } }.maxByOrNull { it.first }?.let { name(it.second) }?.let { "Like $it" }
    }

    private fun List<Pair<Double, Song>>.scaledTo(most: Double): List<Pair<Double, Song>> {
        val sum = sumOf { it.first }
        return if (sum <= most) this else map { (w, s) -> w * most / sum to s }
    }

    /** The favourites' radios blended as they would be at [nowMs]: what the replay scores. */
    suspend fun rankAsOf(taste: Taste, nowMs: Long): List<Song> =
        blendRadios(seedRadios(pickSeeds(taste, taste.session, nowMs)), taste, limit = 50, nowMs = nowMs, explore = true)

    /**
     * A queue made only from taste: for "Your Mix", where nothing is playing yet. Today's seeds are drawn
     * from the listener's favourites (stronger ones more often) and songs other mixes showed this week are
     * held back, so it is a different mix each day.
     */
    suspend fun mixFor(taste: Taste, served: Map<String, Long> = emptyMap(), day: Long = today()): Result<List<Song>> = runCatchingCancellable {
        if (!useV2()) {
            val seeds = dailyPick(taste.seeds, day, slot = 3, n = MIX_SEEDS) { it.weight }
            return@runCatchingCancellable blend(tasteRadios(seeds), taste, emptySet(), served).map { it.copy(origin = Origin.MIX) }
        }
        // Spec v2: this session, today's draw of the favourites, loved songs unheard for a while, and the top songs of up to
        // three favourite artists no radio brought.
        val todays = taste.copy(seeds = dailyPick(taste.seeds, day, slot = 3, n = TASTE_SEEDS) { it.weight })
        val radios = seedRadios(pickSeeds(todays, taste.session, System.currentTimeMillis()))
        val present = radios.flatMap { (_, r) -> r.map(::primaryArtist) }.toSet()
        val tops = coroutineScope {
            artistsMissing(taste.artistAffinity, present, ARTIST_TOPS).map { async { topSongs(it) } }.awaitAll().filterNotNull()
        }
        blend(radios + tops.map { ARTIST_TOP_WEIGHT to it }, taste, emptySet(), served, explore = true).map { it.copy(origin = Origin.MIX) }
    }

    private companion object {
        const val CACHE_MS = 20 * 60 * 1000L
        const val OTHER_SEEDS = 3
        const val MIX_SEEDS = 5
        const val ARTIST_TOPS = 3
        const val ARTIST_TOP_WEIGHT = 0.5

        /** The song playing now counts about as much as three favourites at full strength. */
        const val CURRENT_WEIGHT = 3.0

        /** Heard after it once lately, or more often before; and how much friends must play a song to say so. */
        const val OFTEN = 0.3
        const val POPULAR = 0.3
    }
}
