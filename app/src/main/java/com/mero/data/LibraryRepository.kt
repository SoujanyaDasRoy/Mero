package com.mero.data

import com.mero.data.db.GroupOutboxEntity
import com.mero.data.db.MeroDao
import com.mero.data.db.PlayEventEntity
import com.mero.data.db.PlaylistEntity
import com.mero.data.db.PlaylistSongEntity
import com.mero.data.db.PlaylistSummary
import com.mero.data.db.SmartPlaylistEntity
import com.mero.data.db.SmartPlaylistSummary
import com.mero.data.db.QueueEntity
import com.mero.data.db.SongEntity
import com.mero.domain.Origin
import com.mero.domain.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private fun SongEntity.toDomain() = Song(
    id = id,
    title = title,
    artist = artist,
    album = album,
    durationSec = durationSec,
    thumbnailUrl = thumbnailUrl,
    downloaded = downloadedAt != null,
    sourceUri = sourceUri,
)

private fun Song.toEntity() = SongEntity(
    id = id,
    title = title,
    artist = artist,
    album = album,
    durationSec = durationSec,
    thumbnailUrl = thumbnailUrl,
    sourceUri = sourceUri,
)

/** What the listener told Mero about its suggestions, and what friends lend to them. */
data class Wishes(
    /** "Not interested": video id to (when, artist key). */
    val nopes: Map<String, Pair<Long, String>> = emptyMap(),
    /** "Not now", while it lasts. */
    val notNow: Set<String> = emptySet(),
    /** Playlists marked "Don't use for my taste". */
    val quietPlaylists: Set<String> = emptySet(),
    val friends: FriendsTaste = FriendsTaste(),
)

/**
 * M2's persistence: liked songs, listening history, and the queue survive
 * process death. Everything the UI reads is a Flow so the DB is the single
 * source of truth rather than in-memory Compose state.
 */
class LibraryRepository(
    private val dao: MeroDao,
    private val useV2: () -> Boolean = { true },
    private val wishes: () -> Wishes = { Wishes() },
) {

    /** Called after a change to a group playlist, so it can be sent soon (set by AppContainer). */
    var onGroupEdit: (playlistId: String) -> Unit = {}

    /** The step to record for [kind] if [playlistId] is a group playlist, else null. */
    private suspend fun stepFor(playlistId: String, kind: String, value: String): GroupOutboxEntity? =
        dao.playlistNow(playlistId)?.groupCode?.let {
            GroupOutboxEntity(java.util.UUID.randomUUID().toString(), playlistId, kind, value, System.currentTimeMillis())
        }

    val liked: Flow<List<Song>> = dao.likedSongs().map { rows -> rows.map { it.toDomain() } }
    /** Song id to times played. */
    val playCounts: Flow<Map<String, Int>> =
        dao.playCounts().map { rows -> rows.associate { it.id to it.playCount } }.distinctUntilChanged()
    val downloads: Flow<List<Song>> = dao.downloads().map { rows -> rows.map { it.toDomain() } }
    val recentlyPlayed: Flow<List<Song>> = dao.recentlyPlayed().map { rows -> rows.map { it.toDomain() } }
    val mostPlayed: Flow<List<Song>> = dao.mostPlayed().map { rows -> rows.map { it.toDomain() } }
    val queue: Flow<List<Song>> = dao.queue().map { rows ->
        rows.map { it.song.toDomain().copy(origin = Origin.from(it.origin)) }
    }
    val onDevice: Flow<List<Song>> = dao.onDevice().map { rows -> rows.map { it.toDomain() } }

    /**
     * Keeps songs that have no life outside the library — files from the phone
     * — so they are there to find next time rather than only while playing.
     */
    suspend fun saveSongs(songs: List<Song>) = songs.forEach {
        ensure(it)
        // A file first met through "Open with" was stored with an address
        // that stops working once that visit ends. Adding it properly later
        // has to replace that address, not be ignored because the song exists.
        if (it.sourceUri != null) dao.setSourceUri(it.id, it.sourceUri)
    }

    fun isLiked(songId: String): Flow<Boolean?> = dao.isLiked(songId)

    /** One stored song, for callers that only have its id — the car, mostly. */
    suspend fun song(id: String): Song? = dao.song(id)?.toDomain()

    /** Songs only exist in the DB once they're touched, so upsert before mutating. */
    private suspend fun ensure(song: Song) {
        if (dao.song(song.id) == null) dao.upsertSong(song.toEntity())
    }

    suspend fun markDownloaded(song: Song, downloaded: Boolean) {
        ensure(song)
        dao.setDownloaded(song.id, if (downloaded) System.currentTimeMillis() else null)
    }

    suspend fun clearDownloadedMarkers() = dao.clearDownloadedMarkers()

    suspend fun downloadedIds(): Set<String> = dao.downloadedIds().toSet()

    suspend fun onPlayed(song: Song) {
        ensure(song)
        dao.markPlayed(song.id, System.currentTimeMillis())
    }

    suspend fun onSkipped(song: Song) {
        ensure(song)
        dao.markSkipped(song.id)
    }

    /**
     * Everything the queue needs to know about this listener's taste: likes,
     * the artists behind likes and plays, what was heard lately, and skips.
     * [tauDays] is how fast unheard songs fade as seeds: short for "what I am into
     * this week" (endless play), long for a mix.
     */
    suspend fun taste(tauDays: Double = 45.0, seedLimit: Int = 6): Taste = withContext(Dispatchers.Default) {
        val wishes = wishes()
        val liked = liked.first()
        val now = System.currentTimeMillis()
        val felt = dao.tasteSongs()
        val entries = dao.playlistEntriesNow().filter { it.song.title != UNAVAILABLE_SONG }
        val known = (entries.map { it.song } + felt).associate { it.id to it.toDomain() }
        val quiet = entries.filter { it.playlistId in wishes.quietPlaylists }.mapTo(HashSet()) { it.song.id }
        val taste = tasteOf(
            log = playRows(now).filter { it.trackId !in quiet },
            liked = liked,
            known = known + wishes.friends.known,
            playlists = entries.filter { it.playlistId !in wishes.quietPlaylists }.groupBy { it.playlistId }.values.map { l -> l.map { it.song.id } },
            nopes = wishes.nopes.map { (id, n) -> id to n.second },
            nowMs = now, tauDays = tauDays, seedLimit = seedLimit,
        ).copy(
            // The songs table remembers further back than the log's 180 days.
            plays = felt.associate { it.id to it.playCount },
            lastPlayedAt = felt.mapNotNull { e -> e.lastPlayedAt?.let { e.id to it } }.toMap(),
            recentIds = recentlyPlayed.first().take(RECENT_WINDOW).mapTo(HashSet()) { it.id },
            friends = wishes.friends.songs,
            friendPairs = wishes.friends.pairs,
        )
        if (useV2()) return@withContext taste.copy(nope = taste.nope + wishes.notNow)
        // The 1.13 ranker counts skips over a lifetime.
        val skipped = dao.skipped()
        return@withContext taste.copy(
            skips = skipped.associate { it.id to it.skipCount.toDouble() },
            artistSkips = skipped.groupingBy { primaryArtist(it.toDomain()) }.fold(0.0) { sum, e -> sum + e.skipCount },
            seeds = tasteSeedsLegacy(felt.map { SongStats(it.toDomain(), it.liked, it.playCount, it.lastPlayedAt, it.skipCount) }, now),
        )
    }

    /** The listening log (180 days of it unless asked for less), from every device, as the recommender reads it. */
    suspend fun playRows(nowMs: Long = System.currentTimeMillis(), sinceMs: Long = nowMs - EVENT_KEEP_DAYS * 86_400_000L): List<PlayRow> =
        dao.playEventsSince(sinceMs).map {
            PlayRow(it.trackId, it.artistKey, it.startedAtMs, it.listenedMs, it.durationMs, it.origin, it.restarted)
        }

    /** Every song with a like or a play, and how it went: the material for Rediscover. */
    suspend fun songStats(): List<SongStats> =
        dao.tasteSongs().map { SongStats(it.toDomain(), it.liked, it.playCount, it.lastPlayedAt, it.skipCount) }

    /** Where the player's listening log is written. */
    val playEvents: PlayEventStore = object : PlayEventStore {
        override suspend fun insert(event: PlayEventEntity): Long = dao.insertPlayEvent(event)

        override suspend fun update(id: Long, listenedMs: Long, durationMs: Long, finalized: Boolean) =
            dao.updatePlayEvent(id, listenedMs, durationMs, finalized)
    }

    /**
     * Run once at app start: a play still unfinalized belongs to a process that died
     * mid-track, and the log is kept to the last 180 days and 20,000 plays.
     */
    suspend fun tidyPlayEvents(nowMs: Long = System.currentTimeMillis()) {
        dao.finalizeStalePlayEvents()
        dao.deletePlayEventsBefore(nowMs - EVENT_KEEP_DAYS * 86_400_000L)
        dao.keepNewestPlayEvents(EVENT_KEEP_ROWS)
    }

    /** How the suggestions would have done over the last 28 days ([replay]). */
    suspend fun scoreSuggestions(rank: suspend (Taste, Long) -> List<Song>): Score {
        val taste = taste()
        val likes = dao.tasteSongs().mapNotNull { e -> e.likedAt?.takeIf { e.liked }?.let { e.toDomain() to it } }
        return replay(taste.log, likes, taste.knownSongs, taste.playlists, wishes().nopes.map { (id, n) -> id to n.second }, rank = rank)
    }

    suspend fun playEventCount(): Int = dao.playEventCount()

    suspend fun lastPlayEvents(limit: Int): List<PlayEventEntity> = dao.lastPlayEvents(limit)

    suspend fun toggleLiked(song: Song): Boolean {
        ensure(song)
        val nowLiked = dao.song(song.id)?.liked != true
        dao.setLiked(song.id, nowLiked, if (nowLiked) System.currentTimeMillis() else null)
        return nowLiked
    }

    suspend fun setQueue(songs: List<Song>) {
        songs.forEach { ensure(it) }
        dao.clearQueue()
        dao.addToQueue(songs.mapIndexed { index, song -> QueueEntity(song.id, index, song.origin.name) })
    }

    /**
     * Rewrites queue order only. Unlike [setQueue] it skips the per-song upsert,
     * since reordering can't introduce a song that isn't already stored — which
     * matters because this runs on drop, not once per drag.
     */
    suspend fun reorderQueue(songs: List<Song>) {
        dao.clearQueue()
        dao.addToQueue(songs.mapIndexed { index, song -> QueueEntity(song.id, index, song.origin.name) })
    }

    suspend fun removeFromQueue(songId: String) = dao.removeFromQueue(songId)

    suspend fun clearQueue() = dao.clearQueue()

    /* ---------------------------- playlists ---------------------------- */

    val playlists: Flow<List<PlaylistSummary>> = dao.playlists()
    val smartPlaylists: Flow<List<SmartPlaylistSummary>> = dao.smartPlaylists()

    fun smartPlaylistSongs(summary: SmartPlaylistSummary): Flow<List<Song>> =
        dao.smartPlaylistSongs(summary.rule, summary.minPlayCount, summary.artistFilter)
            .map { rows -> rows.map { it.toDomain() } }

    fun playlistSongs(playlistId: String): Flow<List<Song>> =
        dao.playlistSongs(playlistId).map { rows -> rows.map { it.toDomain() } }

    fun playlist(playlistId: String): Flow<PlaylistEntity?> = dao.playlist(playlistId)

    suspend fun createPlaylist(name: String): String {
        // Random as well as timed: with library sync, two devices making a playlist in the same millisecond
        // must not get the same id.
        val id = "pl-" + System.currentTimeMillis().toString(36) + "-" + java.util.UUID.randomUUID().toString().take(6)
        dao.insertPlaylist(PlaylistEntity(id, name.trim(), System.currentTimeMillis()))
        return id
    }

    suspend fun createSmartPlaylist(
        name: String,
        rule: String,
        minPlayCount: Int = 0,
        artistFilter: String = "",
    ): String {
        val id = "smart-" + System.currentTimeMillis().toString(36)
        dao.insertSmartPlaylist(
            SmartPlaylistEntity(
                id = id,
                name = name.trim(),
                rule = rule,
                minPlayCount = minPlayCount.coerceAtLeast(0),
                artistFilter = artistFilter.trim(),
                createdAt = System.currentTimeMillis(),
            ),
        )
        return id
    }

    suspend fun deleteSmartPlaylist(id: String) = dao.deleteSmartPlaylist(id)

    suspend fun renamePlaylist(id: String, name: String) {
        // The share site keeps names to 80 characters.
        val step = stepFor(id, "rename", name.trim().take(MAX_GROUP_NAME))
        dao.renamePlaylistWithStep(id, name.trim(), step)
        if (step != null) onGroupEdit(id)
    }

    /** A picture the user picked, or null to go back to the first track's cover. */
    suspend fun setPlaylistCover(id: String, uri: String?) =
        dao.setPlaylistCover(id, uri?.takeIf { it.isNotBlank() })

    suspend fun setPlaylistDescription(id: String, text: String?) =
        dao.setPlaylistDescription(id, text?.trim()?.takeIf { it.isNotBlank() })

    suspend fun deletePlaylist(id: String) = dao.deletePlaylist(id)

    /** Appends to the end. False, and nothing changed, when the track is already in the playlist. */
    suspend fun addToPlaylist(playlistId: String, song: Song): Boolean {
        if (dao.isInPlaylist(playlistId, song.id)) return false
        ensure(song)
        // Phone files and podcast episodes have no YouTube id: in a group playlist they stay on this phone.
        val step = if (song.isYouTube) stepFor(playlistId, "add", song.id) else null
        dao.addToPlaylistWithStep(PlaylistSongEntity(playlistId, song.id, dao.nextPositionIn(playlistId)), step)
        if (step != null) onGroupEdit(playlistId)
        return true
    }

    /** How many of [songs] were new to the playlist. */
    suspend fun addToPlaylist(playlistId: String, songs: List<Song>): Int =
        songs.count { addToPlaylist(playlistId, it) }

    suspend fun removeFromPlaylist(playlistId: String, songId: String) {
        val isYouTube = dao.song(songId)?.sourceUri == null
        val step = if (isYouTube) stepFor(playlistId, "remove", songId) else null
        dao.removeFromPlaylistWithStep(playlistId, songId, step)
        if (step != null) onGroupEdit(playlistId)
    }

    /** Fills in (or creates) stored songs, for songs that arrive through a group playlist. */
    suspend fun upsertSongs(songs: List<Song>) = songs.forEach { incoming ->
        val existing = dao.song(incoming.id)
        dao.upsertSong(existing?.copy(
            title = incoming.title, artist = incoming.artist, album = incoming.album,
            durationSec = incoming.durationSec, thumbnailUrl = incoming.thumbnailUrl,
        ) ?: incoming.toEntity())
    }

    /** Stores a song known only by its id until its details can be fetched. */
    suspend fun placeholder(id: String) {
        if (dao.song(id) == null) dao.upsertSong(SongEntity(id, UNAVAILABLE_SONG, "", "", 0, null))
    }

    suspend fun reorderPlaylist(playlistId: String, songs: List<Song>) {
        dao.deletePlaylistSongs(playlistId)
        dao.insertPlaylistSongs(
            songs.mapIndexed { index, song -> PlaylistSongEntity(playlistId, song.id, index) },
        )
    }
}

private const val EVENT_KEEP_DAYS = 180L
private const val EVENT_KEEP_ROWS = 20_000
