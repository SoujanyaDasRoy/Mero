package com.mero.data

import com.mero.domain.Song
import com.zionhuang.innertube.YouTube
import com.zionhuang.innertube.models.SongItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Shelf headings read as titles, not sentences: "Bollywood Hits", not
 * "Bollywood hits". Hyphens count as word breaks ("lo-fi" -> "Lo-Fi"), and a
 * short override list covers the words that aren't just capitalised initials.
 */
internal fun String.titleCase(): String = split(" ").joinToString(" ") { word ->
    ACRONYMS[word] ?: word.split("-").joinToString("-") { part ->
        ACRONYMS[part] ?: part.replaceFirstChar { it.uppercase() }
    }
}

private val ACRONYMS = mapOf(
    "edm" to "EDM", "r&b" to "R&B", "k" to "K", "lo" to "Lo", "fi" to "Fi",
    "dj" to "DJ", "90s" to "90s", "80s" to "80s", "2000s" to "2000s",
)

/** One horizontal shelf on the home screen. */
data class HomeSection(
    val title: String,
    val songs: List<Song>,
    /** Why this shelf is here. Null for the genre feed, which is just browsing. */
    val subtitle: String? = null,
)

/**
 * The artists someone actually listens to, most-played first.
 *
 * There is no account to ask, so taste has to come from the only record Mero
 * has: what has been played on this phone. [ranked] arrives ordered by play
 * count, so position stands in for how often — an artist near the top of that
 * list is weighted more heavily than one near the bottom.
 *
 * Credits are one string with several names in it ("Pritam, Arijit Singh,
 * Shilpa Rao"), and the featured name on one track is often the headline on
 * another, so each name is counted separately. The first name still counts for
 * more, because it is usually whose record it is.
 */
fun topArtists(ranked: List<Song>, limit: Int = 3): List<String> {
    val scores = LinkedHashMap<String, Double>()
    ranked.forEachIndexed { position, song ->
        // Halves roughly every ten tracks down the list, so the top of it
        // decides the result without the tail being ignored entirely.
        val weight = 1.0 / (1.0 + position / 10.0)
        song.artist.split(",", "&", " x ", " feat. ", " ft. ")
            .map { it.trim() }
            .filter { it.length > 1 && it.lowercase() !in GENERIC_CREDITS }
            .forEachIndexed { billing, name ->
                val key = name.lowercase()
                val share = weight / (1.0 + billing * 0.5)
                scores[key] = (scores[key] ?: 0.0) + share
            }
    }
    val display = HashMap<String, String>()
    ranked.forEach { song ->
        song.artist.split(",", "&", " x ", " feat. ", " ft. ")
            .map { it.trim() }
            .forEach { display.putIfAbsent(it.lowercase(), it) }
    }
    return scores.entries
        .sortedByDescending { it.value }
        .take(limit)
        .mapNotNull { display[it.key] }
}

/** Names that describe a compilation rather than someone to hear more of. */
private val GENERIC_CREDITS = setOf(
    "various artists", "various", "unknown", "unknown artist", "topic", "dj",
)

class HomeRepository(private val settings: SettingsStore) {

    /**
     * Discovery seeds. YouTube Music's anonymous home feed is almost entirely
     * album and playlist cards, and the vendored mapper only reads two-row
     * renderers, so no playable songs survive it. Seeding real searches gives
     * shelves of actual, tappable tracks with real artwork.
     *
     * The seeds are genres and moods, not content: every song comes back live
     * from YouTube. The pool is deliberately large so the feed differs between
     * refreshes rather than cycling the same four shelves.
     */
    companion object {
        /** Below this a shelf is a gap with two things in it. */
        private const val MIN_SHELF = 4
        private const val LANGUAGES_KEY = "home_languages"

        /** The shelves that are in one language; every other shelf suits any. */
        val LANGUAGES: Map<String, List<String>> = linkedMapOf(
            "Hindi" to listOf("bollywood hits", "90s bollywood", "arijit singh", "romantic hits", "sufi songs", "ghazals", "old is gold", "monsoon songs"),
            "English" to listOf("top hits", "pop anthems", "indie rock", "classic rock", "2000s pop", "80s classics", "soft rock", "rap classics", "r&b", "indie pop", "metal classics", "blues", "hip hop", "trap"),
            "Punjabi" to listOf("punjabi hits"),
            "Bengali" to listOf("bengali hits", "bengali classics"),
            "Odia" to listOf("odia hits", "sambalpuri songs"),
            "Tamil" to listOf("tamil hits"),
            "Telugu" to listOf("telugu hits"),
            "Malayalam" to listOf("malayalam hits"),
            "Kannada" to listOf("kannada hits"),
            "Marathi" to listOf("marathi hits"),
            "Korean" to listOf("k-pop"),
            "Spanish" to listOf("reggaeton"),
        )

        /** [all] without the shelves in other languages, and with every shelf of the [languages] picked; as it is when none are. */
        fun seedsIn(languages: Set<String>, all: List<String>): List<String> {
            if (languages.isEmpty()) return all
            val picked = LANGUAGES.filterKeys { it in languages }.values.flatten()
            return picked + (all - LANGUAGES.values.flatten().toSet())
        }
    }

    private val _languages = kotlinx.coroutines.flow.MutableStateFlow(settings.string(LANGUAGES_KEY, "").split(',').filter { it in LANGUAGES }.toSet())
    /** "Languages you listen to"; none means all. */
    val languages: kotlinx.coroutines.flow.StateFlow<Set<String>> = _languages

    fun setLanguages(names: Set<String>) {
        settings.putString(LANGUAGES_KEY, names.joinToString(","))
        _languages.value = names
    }

    val seeds: List<String> get() = seedsIn(_languages.value, allSeeds)

    /** Home's shelves in a new order every time; with languages picked, two of theirs come first. */
    fun shuffledSeeds(): List<String> {
        val own = LANGUAGES.filterKeys { it in _languages.value }.values.flatten().shuffled().take(2)
        return own + (seeds - own.toSet()).shuffled()
    }

    private val allSeeds: List<String> = listOf(
        "top hits", "bollywood hits", "lo-fi beats", "indie rock", "hip hop",
        "punjabi hits", "classic rock", "electronic", "jazz", "r&b",
        "acoustic covers", "90s bollywood", "tamil hits", "pop anthems",
        "telugu hits", "arijit singh", "workout songs", "chill vibes",
        "road trip songs", "soft rock", "edm bangers", "rap classics",
        "romantic hits", "sufi songs", "malayalam hits", "kannada hits",
        "2000s pop", "80s classics", "reggaeton", "k-pop", "afrobeats",
        "instrumental focus", "monsoon songs", "party anthems", "ghazals",
        "indie pop", "metal classics", "blues", "house music", "trap",
        "old is gold", "late night drive", "study beats", "feel good",
    )

    /**
     * Shelves built from this phone's own listening, above the genre feed.
     *
     * Mero has no account and never will (CLAUDE.md constraint 1), so there is
     * no profile on a server to ask. What there is: every play is counted
     * locally, and YouTube will happily say what is similar to a given track
     * without knowing who is asking. Between the two — what you keep playing,
     * and what sounds like it — you get most of what a recommendation feed is
     * for, and none of the sign-in.
     *
     * Returns nothing at all for someone who has not played anything yet,
     * which is why the genre feed still exists underneath.
     */
    suspend fun personalSections(
        recentlyPlayed: List<Song>,
        mostPlayed: List<Song>,
        radio: RadioRepository,
        taste: Taste = Taste.None,
        stats: List<SongStats> = emptyList(),
        day: Long = today(),
    ): List<HomeSection> = coroutineScope {
        if (recentlyPlayed.isEmpty() && mostPlayed.isEmpty()) return@coroutineScope emptyList()

        // YouTube tracks only. A podcast episode has no "more like this" and
        // its show is not an artist; skipping them means an evening of
        // podcasts does not wipe the music out of the home screen.
        // Which recent song and which favourite artists get a shelf rotates by day
        // (Freshness.kt), so Home is not the same every morning.
        val seed = dailyPick(recentlyPlayed.filter { it.isYouTube }.distinctBy { it.id }.take(5), day, slot = 20, n = 1) { 1.0 }.firstOrNull()
        val top = topArtists(mostPlayed.ifEmpty { recentlyPlayed }.filter { it.isYouTube }, limit = 8)
        val artists = dailyPick(top, day, slot = 30, n = 3) { name -> 1.0 / (1.0 + top.indexOf(name) * 0.35) }

        val discover = async {
            val seeds = dailyPick(taste.seeds, day, slot = 40, n = 3) { it.weight }
            val pool = seeds.map { s -> async { radio.similar(s.song.id) } }.awaitAll().flatten().shuffled(kotlin.random.Random(day))
            val played = taste.plays.keys + recentlyPlayed.map { it.id }
            discoverFilter(wanted(pool, taste), played, taste.artistAffinity.keys, limit = 15)
                .map { it.copy(origin = com.mero.domain.Origin.MIX) }
                .takeIf { it.size >= MIN_SHELF }
                ?.let { HomeSection("Discover for you", it, "New to you, close to what you play") }
        }
        val rediscovered = rediscover(stats.filter { it.song.id !in taste.nope }, System.currentTimeMillis(), day)
            .takeIf { it.size >= MIN_SHELF }
            ?.let { HomeSection("Rediscover", it, "Songs you loved and haven't heard in a while") }

        val moreLikeThis = seed?.let { song ->
            async {
                radio.radioFor(song.id, taste).getOrNull()
                    ?.filter { it.id != song.id }
                    ?.map { it.copy(origin = com.mero.domain.Origin.MIX) }
                    ?.take(15)
                    ?.takeIf { it.size >= MIN_SHELF }
                    ?.let {
                        HomeSection(
                            title = "More like " + song.title.substringBefore(" ("),
                            songs = it,
                            subtitle = "Because you played it",
                        )
                    }
            }
        }

        val byArtist = artists.map { name ->
            async {
                askYouTube { YouTube.search(name, YouTube.SearchFilter.FILTER_SONG) }.getOrNull()
                    ?.items
                    ?.filterIsInstance<SongItem>()
                    ?.filter { it.id.isNotBlank() }
                    ?.map { it.toDomain() }
                    ?.let { wanted(it, taste) }
                    ?.take(15)
                    ?.takeIf { it.size >= MIN_SHELF }
                    ?.let {
                        HomeSection(
                            title = "More " + name,
                            songs = it,
                            subtitle = "One of your most played",
                        )
                    }
            }
        }

        val onRepeat = mostPlayed.filter { it.id !in taste.nope }
            .take(15)
            .takeIf { it.size >= MIN_SHELF }
            ?.let { HomeSection("On repeat", it, "What you keep coming back to") }

        // Order matters: something familiar, then something adjacent to it,
        // then the artists. A feed that opens with a search result reads as
        // browsing; one that opens with your own listening reads as yours.
        listOfNotNull(onRepeat, moreLikeThis?.await(), discover.await(), rediscovered) + byArtist.mapNotNull { it.await() }
    }

    /** Fetches one shelf per seed, in parallel. Seeds that return nothing are dropped. */
    suspend fun sectionsFor(seedBatch: List<String>, taste: Taste = Taste.None): Result<List<HomeSection>> = runCatchingCancellable {
        coroutineScope {
            seedBatch
                .map { seed ->
                    async {
                        val songs = askYouTube { YouTube.search(seed, YouTube.SearchFilter.FILTER_SONG) }
                            .getOrNull()
                            ?.items
                            ?.filterIsInstance<SongItem>()
                            ?.filter { it.id.isNotBlank() }
                            ?.map { it.toDomain() }
                            ?.let { wanted(it, taste) }
                            ?.shuffled()
                            ?.take(15)
                            .orEmpty()
                        if (songs.isEmpty()) {
                            null
                        } else {
                            HomeSection(seed.titleCase(), songs)
                        }
                    }
                }
                .mapNotNull { it.await() }
        }
    }
}

/**
 * A song appears once on Home. The same track in "On repeat", "More like…"
 * and an artist shelf reads as a feed that has run out of ideas. The first
 * shelf to have a song keeps it; a shelf left with fewer than four is dropped.
 */
fun dedupeShelves(sections: List<HomeSection>, alreadyShown: Set<String>): List<HomeSection> {
    val seen = HashSet(alreadyShown)
    return sections.mapNotNull { section ->
        val fresh = section.songs.filter { seen.add(it.id) }
        if (fresh.size < MIN_SHELF_SIZE) null else section.copy(songs = fresh)
    }
}

/**
 * The genre shelves in the order this listener is likeliest to want them:
 * shelves whose songs are by artists they like and play come first; among
 * equals the order stands. A Hindi listener's feed should not open on
 * Malayalam hits just because that seed came up first.
 */
fun rankShelvesByTaste(sections: List<HomeSection>, artistAffinity: Map<String, Int>): List<HomeSection> {
    if (artistAffinity.isEmpty()) return sections
    return sections
        .withIndex()
        .sortedWith(
            compareByDescending<IndexedValue<HomeSection>> { (_, s) ->
                s.songs.sumOf { artistAffinity[primaryArtist(it)] ?: 0 }
            }.thenBy { it.index },
        )
        .map { it.value }
}

/** Stands in for the artist on the one mix that is built from taste rather than from an artist. */
const val YOUR_MIX = "Your"

/** A "Made for you" mix: one artist this listener loves, and where to start. */
data class MixSeed(
    val artist: String,
    val seed: Song,
    /** For a Daily Mix (spec v2): the group of favourites it is made from, and its two main artists. */
    val dailySeeds: List<Song> = emptyList(),
    val dailyArtists: List<String> = emptyList(),
)

/**
 * One mix per favourite artist, most-loved first, each starting from that
 * artist's song highest in [ranked] (most played, then liked). Only YouTube
 * songs: a podcast show or a phone file has no radio to build a mix from.
 */
fun mixSeeds(ranked: List<Song>, limit: Int = 4): List<MixSeed> {
    val music = ranked.filter { it.isYouTube }
    return topArtists(music, limit).mapNotNull { name ->
        music.firstOrNull { primaryArtist(it) == name.lowercase() }?.let { MixSeed(name, it) }
    }
}

/** Quick moods on Home. Each is a song search, reordered for this listener. */
enum class Mood(val label: String, val query: String) {
    Romance("Romance", "romantic songs"),
    Chill("Chill", "chill songs"),
    Party("Party", "party songs"),
    Workout("Workout", "workout songs"),
    Focus("Focus", "focus instrumental music"),
    Sad("Sad", "sad songs"),
    Devotional("Devotional", "devotional songs"),
    Retro("Retro", "old is gold retro songs"),
}

private const val MIN_SHELF_SIZE = 4
