package com.mero

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.allowHardware
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath
import android.content.Context
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.room.Room
import com.mero.playback.LocalBypassDataSource
import com.mero.playback.MediaCache
import com.mero.playback.StreamResolver
import com.mero.data.HomeRepository
import com.mero.data.ArtistRepository
import com.mero.data.CodecPreference
import com.mero.data.ImportRepository
import com.mero.data.FallbackPlayerApi
import com.mero.data.InnerTubeSearchApi
import com.mero.data.LibraryRepository
import com.mero.data.RadioRepository
import com.mero.data.SearchRepository
import com.mero.data.SettingsStore
import com.mero.playback.BeatHaptics
import com.mero.playback.OutputRouteWatcher
import com.mero.data.VisionOsPlayerApi
import com.mero.data.LyricsRepository
import com.mero.data.db.MIGRATION_1_2
import com.mero.data.db.MIGRATION_2_3
import com.mero.data.db.MIGRATION_3_4
import com.mero.data.db.MIGRATION_4_5
import com.mero.data.db.MIGRATION_5_6
import com.mero.data.db.MeroDatabase
import com.mero.playback.SleepTimer
import com.mero.playback.AudioEffects
import com.mero.data.StreamRepository
import com.mero.data.UpdateRepository
import com.mero.data.YtDlpPlayerApi
import com.zionhuang.innertube.YouTube
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.models.YouTubeLocale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Hand-written DI container, not Koin — the object graph is small enough that a
 * dependency would cost more than it saves. See docs/architecture.md,
 * "Why a hand-written DI container".
 */
class AppContainer(private val context: Context) {

    private val database: MeroDatabase by lazy {
        // An older database is copied aside before Room migrates it, so a migration that goes wrong
        // can be recovered from instead of ending in a library wiped by an update.
        com.mero.data.db.keepCopyBeforeMigration(context.applicationContext, com.mero.data.db.DB_VERSION)
        Room.databaseBuilder(
            context.applicationContext,
            MeroDatabase::class.java,
            "mero.db",
        ).addMigrations(*com.mero.data.db.ALL_MIGRATIONS)
            .build()
    }

    /** Folds the write-ahead log into the database file, so copying the one file copies everything. */
    fun checkpointDatabase() {
        database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").close()
    }

    fun databaseVersion(): Int = database.openHelper.readableDatabase.version

    fun closeDatabase() = database.close()

    val searchRepository: SearchRepository by lazy { SearchRepository(InnerTubeSearchApi) }
    val homeRepository: HomeRepository by lazy { HomeRepository(settings) }
    val settings: SettingsStore by lazy { SettingsStore(context.applicationContext) }
    val beatHaptics: BeatHaptics by lazy { BeatHaptics(context.applicationContext) }
    val outputRoute: OutputRouteWatcher by lazy {
        OutputRouteWatcher(context.applicationContext).also { watcher ->
            // A profile picked by hand has to hold even when no screen has been opened yet.
            val picked = settings.string(SettingsStore.ROUTE_OVERRIDE, "")
            watcher.setOverride(com.mero.playback.OutputRoute.entries.firstOrNull { it.name == picked })
        }
    }
    val artistRepository: ArtistRepository by lazy { ArtistRepository() }
    val importRepository: ImportRepository by lazy { ImportRepository(searchRepository) }
    val radioRepository: RadioRepository by lazy { RadioRepository(settings::recommenderV2) }
    val podcastRepository: com.mero.data.PodcastRepository by lazy { com.mero.data.PodcastRepository() }
    val updateRepository: UpdateRepository by lazy {
        UpdateRepository(context.applicationContext, settings)
    }

    /** Shared between the equalizer screen and the playback service. */
    val audioEffects: AudioEffects by lazy {
        AudioEffects().also { it.restore(settings, outputRoute.route.value.key) }
    }

    val lyricsRepository: LyricsRepository by lazy { LyricsRepository() }

    val sleepTimer: SleepTimer by lazy { SleepTimer() }
    val libraryRepository: LibraryRepository by lazy {
        LibraryRepository(database.dao(), settings::recommenderV2) {
            com.mero.data.Wishes(com.mero.data.Nopes.all(settings), com.mero.data.NotNow.all(settings).keys, com.mero.data.QuietPlaylists.all(settings), tasteSharing.friends)
        }.also { it.onGroupEdit = ::requestGroupSync }
    }

    /** A song was hidden or endless play switched on: what is still to come is planned again (QueueKeeper). */
    val queueNews = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** "Help suggest songs to friends". */
    val tasteSharing: com.mero.data.friends.TasteSharing by lazy {
        com.mero.data.friends.TasteSharing(settings, com.mero.data.friends.FriendsApi(), { meroIdStore.account()?.token }, { libraryRepository }, searchRepository::resolveIds)
    }

    /** Work that outlives a screen: group syncs started by an edit or by Mero coming to the front. */
    val appScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val groupSyncDebouncer by lazy { com.mero.Debouncer(appScope, 3_000) { groupSync.sync(it) } }

    /** Syncs a group playlist 3 s after its last edit, so a burst of edits goes in one request. */
    fun requestGroupSync(playlistId: String) = groupSyncDebouncer.request(playlistId)

    /** Group playlists: keeps them the same on every member's phone (see GroupSync). */
    val groupSync: com.mero.data.GroupSync by lazy {
        com.mero.data.GroupSync(
            dao = database.dao(),
            library = libraryRepository,
            api = com.mero.data.HttpGroupApi,
            resolve = searchRepository::resolveIds,
            saveCover = { playlistId, bytes -> com.mero.data.PlaylistCovers.saveBytes(context.applicationContext, playlistId, bytes) },
            coverForUpload = com.mero.data.PlaylistCovers::forUpload,
        )
    }

    // --- Mero ID and library sync (see data/sync) ---

    val meroIdStore: com.mero.data.sync.MeroIdStore by lazy {
        com.mero.data.sync.MeroIdStore(context.applicationContext, com.mero.data.sync.KeystoreBox())
    }

    val librarySync: com.mero.data.sync.LibrarySync by lazy {
        com.mero.data.sync.LibrarySync(
            database.dao(),
            com.mero.data.sync.HttpMeroIdApi,
            com.mero.data.sync.LibraryState(context.applicationContext, database.dao(), settings) { meroIdStore.deviceId },
            meroIdStore,
        )
    }

    val meroId: com.mero.data.sync.MeroId by lazy {
        com.mero.data.sync.MeroId(
            com.mero.data.sync.HttpMeroIdApi, meroIdStore, database.dao(), librarySync,
            deviceName = { android.os.Build.MODEL?.takeIf { it.isNotBlank() } ?: "Phone" },
        )
    }

    private val librarySyncDebouncer by lazy { com.mero.Debouncer(appScope, 4_000) { librarySync.sync() } }

    /** What plays here, told to the person's other devices as it happens, and their word that the library changed. */
    val live: com.mero.data.live.LiveLink by lazy {
        val fetch = com.mero.Debouncer(appScope, 1_000) { librarySync.sync() } // a big change comes in several parts
        com.mero.data.live.LiveLink(appScope, com.mero.BuildConfig.MERO_SITE, meroIdStore.token) { fetch.request("library") }
    }

    val friends by lazy { com.mero.data.friends.FriendsController(com.mero.data.friends.FriendsApi()) { meroIdStore.account()?.token } }

    /**
     * Library sync after a quiet moment: any change to what is synced asks for one, so a like or a new
     * playlist reaches the other devices within seconds (see [live]). Watching the tables means no screen has to
     * remember to ask. Does nothing until the Mero ID exists.
     */
    fun watchLibraryForSync() {
        database.invalidationTracker.addObserver(
            object : androidx.room.InvalidationTracker.Observer(arrayOf("songs", "playlists", "playlist_songs", "smart_playlists", "play_events")) {
                override fun onInvalidated(tables: Set<String>) {
                    if (meroIdStore.state == com.mero.data.sync.MeroIdStore.State.ON) librarySyncDebouncer.request("library")
                }
            },
        )
    }

    /**
     * At every start: a phone with a Mero ID syncs. A phone without one is asked, in the app (MeroIdOffer), not
     * given one behind its back. A backup restored since the last start brings its own Mero ID; this phone joins it.
     */
    suspend fun startMeroId() {
        com.mero.data.Backup.restoredRecoveryCode(context.applicationContext)?.let { code ->
            val joined = meroId.adoptRestored(code)
            val unknown = joined.exceptionOrNull() is com.mero.data.sync.UnknownCode // that Mero ID was deleted since the backup
            if (joined.isSuccess || unknown) com.mero.data.Backup.clearRestoredRecoveryCode(context.applicationContext)
            if (!unknown) return
        }
        meroId.resume()
    }

    val ytDlpApi: YtDlpPlayerApi by lazy { YtDlpPlayerApi(context.applicationContext) }

    val streamRepository: StreamRepository by lazy {
        StreamRepository(FallbackPlayerApi(VisionOsPlayerApi(), ytDlpApi))
    }

    /** A connection that says nothing for five seconds is given up for a new one, which carries on from the same byte. */
    private fun http() = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(5_000).setReadTimeoutMs(5_000)

    /**
     * HTTP -> resolve mero:// to a live CDN URL -> cache the bytes on disk.
     * Shared by the player and by the next-track warm-up so both fill and read
     * the same cache. See playback/MediaCache.kt.
     */
    fun mediaDataSourceFactory(ctx: Context): CacheDataSource.Factory {
        // DefaultDataSource rather than the HTTP one on its own: a podcast
        // episode is plain https, which HTTP alone handled, but a file picked
        // from the phone is content://, which it cannot open at all.
        val resolving = ResolvingDataSource.Factory(
            DefaultDataSource.Factory(
                ctx.applicationContext,
                http(),
            ),
            StreamResolver(streamRepository),
        )
        return MediaCache.reading(MediaCache.downloads(ctx), MediaCache.get(ctx), resolving)
    }

    /**
     * What the player reads through: files on the phone straight off the disk,
     * everything else through the caches.
     *
     * A local file sent through the streaming cache would be copied into it on
     * every play — pointless IO, and with a 512 MB least-recently-used cache it
     * would push out the streamed songs that cache exists to keep.
     */
    fun playbackDataSourceFactory(ctx: Context): DataSource.Factory {
        val cached = mediaDataSourceFactory(ctx)
        val direct = DefaultDataSource.Factory(ctx.applicationContext)
        return DataSource.Factory {
            LocalBypassDataSource(direct.createDataSource(), cached.createDataSource())
        }
    }

    /** Writes into the download cache rather than reading through it. */
    fun downloadDataSourceFactory(
        ctx: Context,
        codec: CodecPreference? = null,
    ): CacheDataSource.Factory {
        val resolving = ResolvingDataSource.Factory(
            DefaultDataSource.Factory(
                ctx.applicationContext,
                http(),
            ),
            StreamResolver(streamRepository, codec),
        )
        return CacheDataSource.Factory()
            .setCache(MediaCache.downloads(ctx))
            .setUpstreamDataSourceFactory(resolving)
            .setCacheKeyFactory(MediaCache.keyFactory)
    }
}

class MeroApplication : Application(), SingletonImageLoader.Factory {
    val container: AppContainer by lazy { AppContainer(this) }

    /**
     * Cover art is the bulk of Mero's network traffic, and the same covers come
     * back constantly — home shelves, search, queue, player. Coil's defaults
     * keep no disk cache worth the name, so scrolling re-downloaded artwork.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .memoryCache {
                MemoryCache.Builder().maxSizePercent(context, 0.25).build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("artwork").toOkioPath())
                    .maxSizeBytes(192L * 1024 * 1024)
                    .build()
            }
            .crossfade(true)
            // Hardware bitmaps drew nothing at all on an emulator's virtual GPU —
            // every cover blank, no error logged — and the same class of driver
            // bug exists on cheap OEM phones. Covers are small; the heap they
            // cost as software bitmaps is not worth a screen of empty squares.
            .allowHardware(false)
            .build()

    override fun onCreate() {
        super.onCreate()
        initInnerTube()
        // Warm yt-dlp off the playback path, and nothing else. Pre-resolving a
        // handful of guessed tracks here used to run several extractions at
        // once and made the first real play slower, not faster.
        CoroutineScope(Dispatchers.IO).launch { container.ytDlpApi.prepare() }
        container.outputRoute.start()
        CoroutineScope(Dispatchers.IO).launch { container.libraryRepository.tidyPlayEvents() }
        container.appScope.launch(Dispatchers.IO) {
            com.mero.playback.MediaCache.clearStrays(com.mero.playback.MediaCache.downloads(this@MeroApplication), container.libraryRepository.downloadedIds())
        }
        container.watchLibraryForSync()
        com.mero.data.SongReminderWorker.schedule(this)
        com.mero.data.GroupSyncWorker.schedule(this)
        com.mero.data.UpdateCheckWorker.schedule(this)
    }

    /**
     * YouTube's backend now rejects innertube requests that carry no locale or
     * visitorData context — anonymous per-session identifiers every client
     * (logged in or not) is expected to send, not credentials. Without this,
     * /player returns 400 "Precondition check failed". [YouTube.cookie] is
     * never touched here or anywhere in Mero — CLAUDE.md constraint 1, no
     * Google sign-in.
     *
     * ponytail: no DataStore-backed persistence of visitorData across app
     * restarts (upstream's own app caches it). A fresh fetch per cold start is
     * an extra network round-trip, not a correctness problem — add caching if
     * that latency ever actually matters.
     */
    private fun initInnerTube() {
        com.mero.data.separateConnections()
        val locale = Locale.getDefault()
        YouTube.locale = YouTubeLocale(gl = locale.country.ifBlank { "US" }, hl = locale.language.ifBlank { "en" })
        YouTube.visitorData = YouTube.DEFAULT_VISITOR_DATA
        CoroutineScope(Dispatchers.IO).launch {
            com.mero.data.askYouTube { YouTube.visitorData() }.getOrNull()?.let { YouTube.visitorData = it }
        }
    }
}
