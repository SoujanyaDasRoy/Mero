package com.mero.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Natural keys throughout — `videoId` is already a stable global id, so there's
 * no UUID ceremony. See docs/architecture.md.
 */
@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Int,
    val thumbnailUrl: String?,
    val liked: Boolean = false,
    val likedAt: Long? = null,
    val lastPlayedAt: Long? = null,
    val playCount: Int = 0,
    /** When the audio was pinned to the download cache; null means streaming only. */
    val downloadedAt: Long? = null,
    /** Local file or podcast enclosure; null for a YouTube track. See Song.sourceUri. */
    val sourceUri: String? = null,
    /** Times moved on from in its first seconds: the clearest "not this". */
    @ColumnInfo(defaultValue = "0") val skipCount: Int = 0,
)

/** Persisted playback queue; `position` is the order within it. */
@Entity(tableName = "queue")
data class QueueEntity(
    @PrimaryKey val songId: String,
    val position: Int,
    /** Origin name (see com.mero.domain.Origin): who put this song in the queue. */
    @ColumnInfo(defaultValue = "USER_CHOSE") val origin: String = "USER_CHOSE",
)

/** A queued song with the origin it was queued under. */
data class QueuedSong(
    @Embedded val song: SongEntity,
    val origin: String,
)

/**
 * One playback instance of one track: inserted when it starts, updated when it
 * is paused, finalized when it ends or is moved on from. The raw material for
 * learning what this listener finishes, replays and skips.
 */
@Entity(
    tableName = "play_events",
    indices = [Index("trackId"), Index("startedAtMs")],
)
data class PlayEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: String,
    /** primaryArtist(song): the artist key used everywhere new code needs an artist id. */
    val artistKey: String,
    val startedAtMs: Long,
    /** Milliseconds of the track actually heard, from position changes while playing. */
    val listenedMs: Long,
    val durationMs: Long,
    val origin: String,
    /** A replay of the track just heard, rather than a first listen. */
    val restarted: Boolean,
    /** False while it is still playing, or if the process died before it ended. */
    val finalized: Boolean,
    /** Null for a play on this phone; another device's id for a play synced from it (Mero ID). */
    val device: String? = null,
)

/**
 * What the share site holds for each library-sync slot, as far as this phone knows: the hash of the item's
 * content. Sync compares the library as it is now with this, and sends only what differs.
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val slot: String,
    /** What the slot holds, so a deletion can be sent as a tombstone that names it. */
    val kind: String,
    val key: String,
    val hash: String,
)

/**
 * User-created playlists. Unlike songs there's no natural key here — the user
 * invents these — so the id is generated.
 */
@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
    /**
     * A picture the user chose, as a persisted content:// URI. Null means the
     * cover is borrowed from the first track, which is what every playlist
     * started out doing.
     */
    val coverUri: String? = null,
    /** Their own note about what this playlist is for. */
    val description: String? = null,
    /** The group this playlist is synced with on Mero's share site, or null for an ordinary playlist. */
    val groupCode: String? = null,
    /** The newest group step this phone has applied. */
    val groupSeq: Long = 0,
)

/**
 * A change made on this phone to a group playlist and not yet accepted by the share site. Sent, then
 * deleted, by GroupSync; the random [opId] lets the site ignore a step it already has.
 */
@Entity(tableName = "group_outbox")
data class GroupOutboxEntity(
    @PrimaryKey val opId: String,
    val playlistId: String,
    /** add, remove or rename */
    val kind: String,
    /** A video id, or the new name. */
    val value: String?,
    val createdAt: Long,
)

@Entity(tableName = "playlist_songs", primaryKeys = ["playlistId", "songId"])
data class PlaylistSongEntity(
    val playlistId: String,
    val songId: String,
    val position: Int,
)

@Entity(tableName = "smart_playlists")
data class SmartPlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val rule: String,
    val minPlayCount: Int = 0,
    val artistFilter: String = "",
    val createdAt: Long,
)

/** One song in one playlist, with the song, for library sync. */
data class PlaylistEntryRow(
    val playlistId: String,
    val position: Int,
    @Embedded val song: SongEntity,
)

/** A playlist plus the count and cover art the list screen needs, in one query. */
data class PlaylistSummary(
    val id: String,
    val name: String,
    val createdAt: Long,
    val trackCount: Int,
    val artworkUrl: String?,
    val coverUri: String? = null,
    val description: String? = null,
    val groupCode: String? = null,
) {
    /** The chosen picture if there is one, otherwise the first track's cover. */
    val displayArtwork: String? get() = coverUri ?: artworkUrl
}

data class SmartPlaylistSummary(
    val id: String,
    val name: String,
    val rule: String,
    val minPlayCount: Int,
    val artistFilter: String,
    val trackCount: Int,
)

/** How often a song was played, for sorting a list by it. */
data class PlayCount(val id: String, val playCount: Int)

@Dao
interface MeroDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSong(song: SongEntity)

    @Query("UPDATE songs SET sourceUri = :uri WHERE id = :id")
    suspend fun setSourceUri(id: String, uri: String?)

    @Query("SELECT * FROM songs WHERE id = :id")
    suspend fun song(id: String): SongEntity?

    @Query("SELECT * FROM songs WHERE liked = 1 ORDER BY likedAt DESC")
    fun likedSongs(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE lastPlayedAt IS NOT NULL ORDER BY lastPlayedAt DESC LIMIT 50")
    fun recentlyPlayed(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE downloadedAt IS NOT NULL ORDER BY downloadedAt DESC")
    fun downloads(): Flow<List<SongEntity>>

    @Query("SELECT id FROM songs WHERE downloadedAt IS NOT NULL")
    suspend fun downloadedIds(): List<String>

    @Query("UPDATE songs SET downloadedAt = :at WHERE id = :id")
    suspend fun setDownloaded(id: String, at: Long?)

    @Query("UPDATE songs SET downloadedAt = NULL WHERE downloadedAt IS NOT NULL")
    suspend fun clearDownloadedMarkers()

    /** Everything the listener has shown a feeling about, for building taste. */
    @Query("SELECT * FROM songs WHERE liked = 1 OR playCount > 0")
    suspend fun tasteSongs(): List<SongEntity>

    @Query("SELECT id, playCount FROM songs WHERE playCount > 0")
    fun playCounts(): Flow<List<PlayCount>>

    @Query("SELECT * FROM songs WHERE playCount > 0 ORDER BY playCount DESC LIMIT 50")
    fun mostPlayed(): Flow<List<SongEntity>>

    /** Files added from the phone, most recently added first. */
    @Query("SELECT * FROM songs WHERE sourceUri LIKE 'content:%' OR sourceUri LIKE 'file:%' ORDER BY rowid DESC")
    fun onDevice(): Flow<List<SongEntity>>

    @Query("UPDATE songs SET liked = :liked, likedAt = :at WHERE id = :id")
    suspend fun setLiked(id: String, liked: Boolean, at: Long?)

    @Query("SELECT liked FROM songs WHERE id = :id")
    fun isLiked(id: String): Flow<Boolean?>

    @Query("UPDATE songs SET lastPlayedAt = :at, playCount = playCount + 1 WHERE id = :id")
    suspend fun markPlayed(id: String, at: Long)

    @Query("UPDATE songs SET skipCount = skipCount + 1 WHERE id = :id")
    suspend fun markSkipped(id: String)

    @Query("SELECT * FROM songs WHERE skipCount > 0")
    suspend fun skipped(): List<SongEntity>

    /* ------------------------------ queue ------------------------------ */

    @Query("DELETE FROM queue")
    suspend fun clearQueue()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addToQueue(entries: List<QueueEntity>)

    @Query(
        """
        SELECT s.*, q.origin AS origin FROM songs s
        INNER JOIN queue q ON q.songId = s.id
        ORDER BY q.position ASC
        """,
    )
    fun queue(): Flow<List<QueuedSong>>

    /* ------------------------------ play events ------------------------------ */

    @Insert
    suspend fun insertPlayEvent(event: PlayEventEntity): Long

    @Query("UPDATE play_events SET listenedMs = :listenedMs, durationMs = :durationMs, finalized = :finalized WHERE id = :id")
    suspend fun updatePlayEvent(id: Long, listenedMs: Long, durationMs: Long, finalized: Boolean)

    @Query("SELECT COUNT(*) FROM play_events")
    suspend fun playEventCount(): Int

    @Query("SELECT * FROM play_events ORDER BY startedAtMs DESC, id DESC LIMIT :limit")
    suspend fun lastPlayEvents(limit: Int): List<PlayEventEntity>

    /** Anything still unfinalized when the app starts belongs to a process that died mid-track. */
    @Query("UPDATE play_events SET finalized = 1 WHERE finalized = 0")
    suspend fun finalizeStalePlayEvents()

    @Query("DELETE FROM play_events WHERE startedAtMs < :cutoffMs")
    suspend fun deletePlayEventsBefore(cutoffMs: Long)

    @Query("DELETE FROM play_events WHERE id NOT IN (SELECT id FROM play_events ORDER BY startedAtMs DESC, id DESC LIMIT :keep)")
    suspend fun keepNewestPlayEvents(keep: Int)

    @Query("DELETE FROM queue WHERE songId = :songId")
    suspend fun removeFromQueue(songId: String)

    /* ---------------------------- playlists ---------------------------- */

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity)

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    suspend fun renamePlaylist(id: String, name: String)

    @Query("UPDATE playlists SET coverUri = :uri WHERE id = :id")
    suspend fun setPlaylistCover(id: String, uri: String?)

    @Query("UPDATE playlists SET description = :text WHERE id = :id")
    suspend fun setPlaylistDescription(id: String, text: String?)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylistRow(id: String)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :id")
    suspend fun deletePlaylistSongs(id: String)

    @Transaction
    suspend fun deletePlaylist(id: String) {
        deletePlaylistSongs(id)
        deleteOutboxOf(id)
        deletePlaylistRow(id)
    }

    @Insert
    suspend fun insertOutbox(entry: GroupOutboxEntity)

    /** In the order the edits were made (insertion order; the clock can go backwards). */
    @Query("SELECT * FROM group_outbox WHERE playlistId = :playlistId ORDER BY rowid")
    suspend fun outbox(playlistId: String): List<GroupOutboxEntity>

    @Query("DELETE FROM group_outbox WHERE opId IN (:opIds)")
    suspend fun deleteOutboxChunk(opIds: List<String>)

    /** In chunks: Android 9-11's SQLite refuses a statement with more than 999 values. */
    @Transaction
    suspend fun deleteOutbox(opIds: List<String>) {
        opIds.chunked(500).forEach { deleteOutboxChunk(it) }
    }

    @Query("DELETE FROM group_outbox WHERE playlistId = :playlistId")
    suspend fun deleteOutboxOf(playlistId: String)

    @Query("UPDATE playlists SET groupCode = :code, groupSeq = :seq WHERE id = :playlistId")
    suspend fun setGroup(playlistId: String, code: String?, seq: Long)

    @Query("SELECT * FROM playlists WHERE groupCode IS NOT NULL")
    suspend fun groupPlaylists(): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE groupCode = :code LIMIT 1")
    suspend fun playlistByGroup(code: String): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun playlistNow(id: String): PlaylistEntity?

    /** A song added to a playlist and, for a group playlist, the step that tells the others. */
    @Transaction
    suspend fun addToPlaylistWithStep(entry: PlaylistSongEntity, step: GroupOutboxEntity?) {
        insertPlaylistSong(entry)
        step?.let { insertOutbox(it) }
    }

    @Transaction
    suspend fun removeFromPlaylistWithStep(playlistId: String, songId: String, step: GroupOutboxEntity?) {
        removeFromPlaylist(playlistId, songId)
        step?.let { insertOutbox(it) }
    }

    @Transaction
    suspend fun renamePlaylistWithStep(id: String, name: String, step: GroupOutboxEntity?) {
        renamePlaylist(id, name)
        step?.let { insertOutbox(it) }
    }

    @Query("SELECT songId FROM playlist_songs WHERE playlistId = :playlistId ORDER BY position")
    suspend fun playlistSongIds(playlistId: String): List<String>

    /** Runs [block] as one transaction: edits from elsewhere wait until it is done. */
    @Transaction
    suspend fun runInTransaction(block: suspend () -> Unit) {
        block()
    }

    /** A group playlist's state after a sync, written in one go so a failed sync changes nothing. */
    @Transaction
    suspend fun applyGroupState(playlistId: String, songIds: List<String>, name: String?, code: String, seq: Long) {
        // Deleted while the sync was running: write nothing, or its songs would outlive it.
        if (playlistNow(playlistId) == null) return
        deletePlaylistSongs(playlistId)
        insertPlaylistSongs(songIds.mapIndexed { i, id -> PlaylistSongEntity(playlistId, id, i) })
        name?.let { renamePlaylist(playlistId, it) }
        setGroup(playlistId, code, seq)
    }

    /**
     * Cover art is borrowed from the first track, so a playlist looks like
     * something without the user doing any work.
     */
    @Query(
        """
        SELECT p.id AS id, p.name AS name, p.createdAt AS createdAt,
               p.coverUri AS coverUri, p.description AS description, p.groupCode AS groupCode,
               (SELECT COUNT(*) FROM playlist_songs ps WHERE ps.playlistId = p.id) AS trackCount,
               (SELECT s.thumbnailUrl FROM playlist_songs ps
                  INNER JOIN songs s ON s.id = ps.songId
                  WHERE ps.playlistId = p.id
                  ORDER BY ps.position ASC LIMIT 1) AS artworkUrl
        FROM playlists p
        ORDER BY p.createdAt DESC
        """,
    )
    fun playlists(): Flow<List<PlaylistSummary>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSmartPlaylist(playlist: SmartPlaylistEntity)

    @Query("DELETE FROM smart_playlists WHERE id = :id")
    suspend fun deleteSmartPlaylist(id: String)

    @Query(
        """
        SELECT sp.id AS id, sp.name AS name, sp.rule AS rule,
               sp.minPlayCount AS minPlayCount, sp.artistFilter AS artistFilter,
               (SELECT COUNT(*) FROM songs s
                WHERE (sp.rule = 'most' AND s.playCount > 0)
                   OR (sp.rule = 'recent' AND s.lastPlayedAt IS NOT NULL)
                   OR (sp.rule = 'liked' AND s.liked = 1)
                   OR (sp.rule = 'downloads' AND s.downloadedAt IS NOT NULL)
                   OR (sp.rule = 'custom' AND
                       (sp.minPlayCount = 0 OR s.playCount >= sp.minPlayCount) AND
                       (sp.artistFilter = '' OR s.artist LIKE '%' || sp.artistFilter || '%'))
               ) AS trackCount
        FROM smart_playlists sp
        ORDER BY sp.createdAt DESC
        """,
    )
    fun smartPlaylists(): Flow<List<SmartPlaylistSummary>>

    @Query(
        """
        SELECT s.* FROM songs s
        WHERE (:rule = 'most' AND s.playCount > 0)
           OR (:rule = 'recent' AND s.lastPlayedAt IS NOT NULL)
           OR (:rule = 'liked' AND s.liked = 1)
           OR (:rule = 'downloads' AND s.downloadedAt IS NOT NULL)
           OR (:rule = 'custom' AND
               (:minPlayCount = 0 OR s.playCount >= :minPlayCount) AND
               (:artistFilter = '' OR s.artist LIKE '%' || :artistFilter || '%'))
        ORDER BY
            CASE WHEN :rule = 'most' THEN s.playCount ELSE 0 END DESC,
            CASE WHEN :rule = 'recent' THEN s.lastPlayedAt ELSE 0 END DESC,
            CASE WHEN :rule = 'liked' THEN s.likedAt ELSE 0 END DESC,
            s.lastPlayedAt DESC
        """,
    )
    fun smartPlaylistSongs(
        rule: String,
        minPlayCount: Int,
        artistFilter: String,
    ): Flow<List<SongEntity>>

    @Query("SELECT * FROM playlists WHERE id = :id")
    fun playlist(id: String): Flow<PlaylistEntity?>

    @Query(
        """
        SELECT s.* FROM songs s
        INNER JOIN playlist_songs ps ON ps.songId = s.id
        WHERE ps.playlistId = :playlistId
        ORDER BY ps.position ASC
        """,
    )
    fun playlistSongs(playlistId: String): Flow<List<SongEntity>>

    // --- library sync ---

    @Query("SELECT * FROM sync_state")
    suspend fun syncState(): List<SyncStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSyncState(rows: List<SyncStateEntity>)

    @Query("DELETE FROM sync_state")
    suspend fun clearSyncState()

    @Query("SELECT * FROM songs WHERE liked = 1 AND sourceUri IS NULL")
    suspend fun likedNow(): List<SongEntity>

    @Query("SELECT * FROM songs WHERE downloadedAt IS NOT NULL AND sourceUri IS NULL")
    suspend fun downloadedNow(): List<SongEntity>

    @Query("SELECT * FROM playlists")
    suspend fun playlistsNow(): List<PlaylistEntity>

    @Query(
        "SELECT ps.playlistId AS playlistId, ps.position AS position, s.* FROM playlist_songs ps " +
            "JOIN songs s ON s.id = ps.songId WHERE s.sourceUri IS NULL",
    )
    suspend fun playlistEntriesNow(): List<PlaylistEntryRow>

    @Query("SELECT * FROM smart_playlists")
    suspend fun smartPlaylistsNow(): List<SmartPlaylistEntity>

    @Query("SELECT * FROM play_events WHERE device IS NULL AND finalized = 1 AND startedAtMs >= :fromMs")
    suspend fun ownPlayEventsSince(fromMs: Long): List<PlayEventEntity>

    /** Every finished play since then, from every device: what taste is weighed from (spec v2). */
    @Query("SELECT * FROM play_events WHERE finalized = 1 AND startedAtMs >= :fromMs")
    suspend fun playEventsSince(fromMs: Long): List<PlayEventEntity>

    @Query("DELETE FROM play_events WHERE device = :device AND startedAtMs >= :fromMs AND startedAtMs < :toMs")
    suspend fun deleteDevicePlays(device: String, fromMs: Long, toMs: Long)

    @Insert
    suspend fun insertPlayEvents(events: List<PlayEventEntity>)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun deletePlaylistSong(playlistId: String, songId: String)

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun nextPositionIn(playlistId: String): Int

    @Query("SELECT EXISTS(SELECT 1 FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId)")
    suspend fun isInPlaylist(playlistId: String, songId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistSong(entry: PlaylistSongEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistSongs(entries: List<PlaylistSongEntity>)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun removeFromPlaylist(playlistId: String, songId: String)
}

/**
 * Adds playlists without touching the existing tables — liked songs and
 * listening history survive the upgrade.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlists (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlist_songs (
                playlistId TEXT NOT NULL,
                songId TEXT NOT NULL,
                position INTEGER NOT NULL,
                PRIMARY KEY(playlistId, songId)
            )
            """.trimIndent(),
        )
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE songs ADD COLUMN downloadedAt INTEGER")
    }
}

/**
 * The schema version, in one place. Raising it needs a migration from the old version in
 * [ALL_MIGRATIONS] and a schema file in app/schemas (the build writes it); MigrationChainTest fails
 * if either is missing, because a database that cannot be migrated is a library wiped on update.
 */
const val DB_VERSION = 10

@Database(
    entities = [
        SongEntity::class,
        QueueEntity::class,
        PlaylistEntity::class,
        PlaylistSongEntity::class,
        SmartPlaylistEntity::class,
        PlayEventEntity::class,
        GroupOutboxEntity::class,
        SyncStateEntity::class,
    ],
    version = DB_VERSION,
    exportSchema = true,
)
abstract class MeroDatabase : RoomDatabase() {
    abstract fun dao(): MeroDao
}

/**
 * The listening log (play_events) and where each queued song came from.
 *
 * The queue's origin column defaults to USER_CHOSE, which is what every song in a
 * queue saved before this version was: nothing then marked anything as suggested.
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE queue ADD COLUMN origin TEXT NOT NULL DEFAULT 'USER_CHOSE'")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS play_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                trackId TEXT NOT NULL,
                artistKey TEXT NOT NULL,
                startedAtMs INTEGER NOT NULL,
                listenedMs INTEGER NOT NULL,
                durationMs INTEGER NOT NULL,
                origin TEXT NOT NULL,
                restarted INTEGER NOT NULL,
                finalized INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_play_events_trackId ON play_events (trackId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_play_events_startedAtMs ON play_events (startedAtMs)")
    }
}

/** Skips, so the queue can learn what this listener moves on from. */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE songs ADD COLUMN skipCount INTEGER NOT NULL DEFAULT 0")
    }
}

/** Songs that are not YouTube tracks: files from the phone, podcast episodes. */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE songs ADD COLUMN sourceUri TEXT")
    }
}

/**
 * Playlists gain a cover and a description.
 *
 * Both nullable with no default: an existing playlist has neither, and null is
 * what "borrow the first track's cover" already means everywhere it is read.
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE playlists ADD COLUMN coverUri TEXT")
        db.execSQL("ALTER TABLE playlists ADD COLUMN description TEXT")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS smart_playlists (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                rule TEXT NOT NULL,
                minPlayCount INTEGER NOT NULL DEFAULT 0,
                artistFilter TEXT NOT NULL DEFAULT '',
                createdAt INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }
}

/** Group playlists: which group a playlist follows, and this phone's unsent changes to it. */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE playlists ADD COLUMN groupCode TEXT")
        db.execSQL("ALTER TABLE playlists ADD COLUMN groupSeq INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS group_outbox (
                opId TEXT NOT NULL PRIMARY KEY,
                playlistId TEXT NOT NULL,
                kind TEXT NOT NULL,
                value TEXT,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }
}

/** Library sync (Mero ID): where a play came from, and what the share site holds. Nothing existing changes. */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE play_events ADD COLUMN device TEXT")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_state (slot TEXT NOT NULL PRIMARY KEY, kind TEXT NOT NULL, key TEXT NOT NULL, hash TEXT NOT NULL)")
    }
}

/** Every migration, oldest first. The database is opened with exactly these; nothing is ever dropped to fit. */
val ALL_MIGRATIONS: Array<Migration> = arrayOf(
    MIGRATION_1_2,
    MIGRATION_2_3,
    MIGRATION_3_4,
    MIGRATION_4_5,
    MIGRATION_5_6,
    MIGRATION_6_7,
    MIGRATION_7_8,
    MIGRATION_8_9,
    MIGRATION_9_10,
)
