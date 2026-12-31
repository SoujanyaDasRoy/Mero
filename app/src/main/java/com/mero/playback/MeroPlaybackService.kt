package com.mero.playback

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import com.mero.data.friends.together
import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.C
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.mero.MainActivity
import com.mero.MeroApplication
import com.mero.data.LibraryRepository
import com.mero.data.SettingsStore
import com.mero.data.SongOrder
import com.mero.data.inOrder
import com.mero.domain.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Free, with no code of our own: notification, lock-screen controls,
 * Bluetooth/headset buttons, Android Auto. See docs/architecture.md,
 * "Why MediaSessionService rather than a plain foreground service".
 */
class MeroPlaybackService : MediaLibraryService() {

    /**
     * A library session rather than a plain one: Android Auto can control a
     * plain session, but it can only *browse* a library one, and a car screen
     * with nothing to pick from is a remote control for whatever the phone
     * happened to be playing. See [CarBrowseTree].
     */
    private var mediaSession: MediaLibrarySession? = null

    /** Outlives the composition; the session answers buttons the UI never sees. */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var library: LibraryRepository
    private lateinit var settings: SettingsStore
    private lateinit var search: com.mero.data.SearchRepository
    private lateinit var radio: com.mero.data.RadioRepository
    private lateinit var events: com.mero.data.PlayEventRecorder

    /**
     * The car's last search. A tap on a result arrives later as a bare id, and
     * searching again to rebuild the list could come back in another order.
     */
    private var lastCarSearch: Pair<String, List<Song>>? = null

    private var recovery: PlaybackRecovery? = null
    private var resumeAfter: ResumeAfterInterruption? = null
    private var playThroughCalls: PlayThroughCalls? = null

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val container = (application as MeroApplication).container
        library = container.libraryRepository
        settings = container.settings
        search = container.searchRepository
        radio = container.radioRepository

        val music = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(
                    container.playbackDataSourceFactory(this),
                    // Podcast episodes are mostly MP3 without a seek table, and
                    // without this ExoPlayer refuses to seek in them at all —
                    // no scrubbing through a two-hour episode, no resuming in
                    // the middle. Estimating from the bitrate is what every
                    // podcast app does.
                    DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true),
                ).setLoadErrorHandlingPolicy(FreshAddressPolicy(container.streamRepository::invalidate)),
            )
            .setLoadControl(
                // Defaults wait 2.5s of buffered audio before starting. For a
                // 160 kbps stream that is pure dead time on top of extraction.
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        /* minBufferMs = */ 30_000,
                        /* maxBufferMs = */ 300_000,
                        /* bufferForPlaybackMs = */ 500,
                        /* bufferForPlaybackAfterRebufferMs = */ 1_500,
                    )
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build(),
            )
            .setAudioAttributes(music, /* handleAudioFocus = */ true)
            .setRenderersFactory(
                // Mero's own audio stages live in here — see MeroRenderersFactory.
                MeroRenderersFactory(
                    this,
                    container.audioEffects.processor,
                    container.audioEffects.crossfeedProcessor,
                    container.audioEffects.dynamics,
                    container.audioEffects.spectrum,
                ),
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

        // The chosen speed was only ever applied by the UI, so playback that
        // starts without it — a headset button on a cold start — ran at 1x
        // whatever the setting said.
        player.setPlaybackSpeed(settings.float(SettingsStore.PLAYBACK_SPEED, 1f))

        val keeper = QueueKeeper(player, library, container.radioRepository, container.friends, serviceScope) { settings.boolean("toggle_infinite", true) }

        // Here rather than on the screen: the screen stops listening once the phone is locked,
        // which is when headphones tend to get unplugged.
        serviceScope.launch {
            container.outputRoute.route.collect { container.audioEffects.loadRoute(settings, it.key) }
        }
        serviceScope.launch {
            container.audioEffects.skipSilence.collect { player.skipSilenceEnabled = it }
        }

        recovery = PlaybackRecovery(this, player, invalidate = { id ->
            container.streamRepository.invalidate(id)
            MediaCache.invalidateStreaming(id)
        }, networkBack = { keeper.networkBack() }).also { it.start() }

        // Read when the interruption happens, so flipping the setting applies
        // straight away without restarting the service.
        resumeAfter = ResumeAfterInterruption(this, player) {
            settings.boolean("toggle_" + RESUME_AFTER_TOGGLE, true)
        }.also { it.start() }

        // Remember where playback stopped. Without this a headset button
        // pressed the next morning would restart the queue from the top.
        events = com.mero.data.PlayEventRecorder(
            library.playEvents,
            CoroutineScope(SupervisorJob() + Dispatchers.IO),
        )
        player.addListener(object : Player.Listener {
            /** The track last counted as played, so pausing and resuming it counts once. */
            private var counted: String? = null

            override fun onPlaybackParametersChanged(parameters: androidx.media3.common.PlaybackParameters) {
                container.audioEffects.spectrum.speed = parameters.speed
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                container.audioEffects.spectrum.setPlaying(isPlaying)
                if (!isPlaying) {
                    events.onPaused(player.currentPosition)
                    saveResumePoint(player)
                    return
                }
                // Counted here, when it actually starts, and here only. The
                // app used to count songs someone tapped and nothing else, so
                // everything that played next on its own was missing from
                // Recently played, Most played, the home shelves built from
                // them — and from the resume point.
                val item = player.currentMediaItem ?: return
                events.onPlaying(trackOf(item), player.currentPosition)
                if (item.mediaId == counted) return
                counted = item.mediaId
                serviceScope.launch { library.onPlayed(songFrom(item)) }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // A repeat of the same track is a new listen.
                counted = null
                // The previous track's end was reported by onPositionDiscontinuity, which comes first.
                if (mediaItem != null && player.isPlaying) {
                    events.onPlaying(
                        trackOf(mediaItem),
                        player.currentPosition,
                        restarted = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
                    )
                }
                saveResumePoint(player)
            }

            /**
             * A skip: moving on from a song that had started playing but was
             * less than half a minute in. The clearest "not this" there is,
             * and what the queue learns from (see Taste). Going back to the
             * previous song is not a skip; a song that never started (still
             * loading) is not rejected, just slow.
             */
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                val sameItem = oldPosition.mediaItem?.mediaId == newPosition.mediaItem?.mediaId &&
                    oldPosition.mediaItemIndex == newPosition.mediaItemIndex
                when {
                    // Ended, skipped, or replaced by another queue (or the same song tapped again).
                    reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION ||
                        reason == Player.DISCONTINUITY_REASON_REMOVE || !sameItem ->
                        events.onTrackEnded(oldPosition.positionMs, oldPosition.mediaItem?.let { songFrom(it).durationSec * 1000L } ?: 0L) // the player already answers for the next song
                    reason == Player.DISCONTINUITY_REASON_SEEK ->
                        events.onSeek(oldPosition.positionMs, newPosition.positionMs)
                }
                if (reason != Player.DISCONTINUITY_REASON_SEEK) return
                if (oldPosition.mediaItemIndex == newPosition.mediaItemIndex) return
                if (oldPosition.positionMs !in SKIP_MIN_MS until SKIP_WINDOW_MS) return
                if (!player.shuffleModeEnabled && newPosition.mediaItemIndex < oldPosition.mediaItemIndex) return
                val item = oldPosition.mediaItem ?: return
                serviceScope.launch { library.onSkipped(songFrom(item)) }
                keeper.songSkipped()
            }
        })

        // The person's other devices see what plays here as it happens, and one of them can play on from here.
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                    )
                ) container.live.say(said(player))
            }
        })
        serviceScope.launch { container.live.pause.collect { player.pause() } }
        serviceScope.launch {
            // The player says it plays before the sound moves, by up to a second. Sent on only when it is news (LiveLink).
            while (true) {
                delay(3_000)
                if (player.isPlaying) container.live.say(said(player))
            }
        }

        ListeningTogether(player, container.friends, container.live, serviceScope) { id ->
            serviceScope.launch(Dispatchers.IO) { container.streamRepository.prefetch(id) }
        }.start()
        keeper.start(container.queueNews)
        FriendNotes(this, settings, container.friends, container.live, serviceScope).start()
        val calls = PlayThroughCalls(this, player, music).also { playThroughCalls = it }
        val sessionPlayer = SkipIgnoresRepeatOne(player, calls::beforePlay)
        // "With Riya and Arun" where the notification and the lock screen say the artist.
        serviceScope.launch {
            combine(container.friends.overview, container.friends.shared) { o, s -> o?.together(s)?.line }.distinctUntilChanged().collect { sessionPlayer.together = it }
        }
        mediaSession = MediaLibrarySession.Builder(this, sessionPlayer, LibraryCallback())
            // Without this the notification is not tappable: Media3 only makes
            // it open something if the session says what to open. Tapping it
            // did nothing at all.
            //
            // FLAG_ACTIVITY_SINGLE_TOP so it returns to the running instance
            // rather than stacking a second one, which would build a fresh
            // MediaController and leave the player mid-track behind it.
            .setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java)
                        .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()

        // The playback notification's status-bar icon is Mero's mark, not
        // Media3's generic one.
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider(this).apply { setSmallIcon(com.mero.R.drawable.ic_stat_mero) },
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    override fun onDestroy() {
        (application as MeroApplication).container.live.say(null)
        recovery?.stop()
        recovery = null
        resumeAfter?.release()
        resumeAfter = null
        playThroughCalls?.release()
        playThroughCalls = null
        mediaSession?.run {
            events.onPaused(player.currentPosition)
            events.close()
            saveResumePoint(player)
            player.release()
            release()
        }
        mediaSession = null
        serviceScope.cancel()
        super.onDestroy()
    }

    /** This phone's song for the other devices; null for what they could not play. */
    private fun said(player: Player): com.mero.data.live.Said? {
        val song = player.currentMediaItem?.let(::songFrom)?.takeIf { it.isYouTube } ?: return null
        val on = player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING
        return com.mero.data.live.Said(
            song.id, song.title, song.artist, song.thumbnailUrl, player.duration.coerceAtLeast(0), player.currentPosition.coerceAtLeast(0),
            on && player.playWhenReady, player.playbackParameters.speed, System.currentTimeMillis(),
        )
    }

    /** The player's current track as the listening log knows it. */
    private fun trackOf(item: MediaItem): com.mero.data.PlayingTrack {
        val song = songFrom(item)
        return com.mero.data.PlayingTrack(song.id, com.mero.data.artistKey(song), durationNow(), song.origin)
    }

    private fun durationNow(): Long = mediaSession?.player?.duration?.takeIf { it > 0 } ?: 0L

    private fun saveResumePoint(player: Player) {
        if (player.mediaItemCount == 0) return
        settings.putString(SettingsStore.RESUME_SONG_ID, player.currentMediaItem?.mediaId.orEmpty())
        player.currentMediaItem?.let { settings.putString(SettingsStore.RESUME_ORIGIN, originOf(it).name) }
        settings.putLong(SettingsStore.RESUME_POSITION_MS, player.currentPosition)
    }

    /**
     * Answers a play button pressed when there is nothing loaded.
     *
     * A button on a pair of earbuds does not go to the app; it goes to
     * whichever media session Android thinks is yours. If Mero has just been
     * started by that press — or has been sitting with an empty player since
     * launch — the session exists but its queue does not, and a play command
     * against an empty timeline does nothing at all. Media3 asks this callback
     * what to play in exactly that case; without it, the press is silent.
     *
     * The queue is the one the app last persisted, resumed at the track and
     * position it stopped at.
     */
    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = serviceScope.future {
            // Failing the future is how Media3 is told there is nothing to
            // resume; returning an empty list puts the player into a state it
            // cannot play out of.
            val resume = resumeQueue(library, settings) ?: error("No queue to resume")
            MediaSession.MediaItemsWithStartPosition(resume.songs.map(::mediaItemFor), 0, resume.positionMs)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(
                LibraryResult.ofItem(
                    folder(CarBrowseTree.ROOT, "Mero"),
                    // Without this the car shows no search button at all.
                    LibraryParams.Builder()
                        .setExtras(android.os.Bundle().apply { putBoolean(SEARCH_SUPPORTED, true) })
                        .build(),
                ),
            )

        /** Search typed or spoken on the car's own search screen. */
        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = serviceScope.future {
            carSearch(query).fold(
                onSuccess = {
                    session.notifySearchResultChanged(browser, query, it.size, params)
                    LibraryResult.ofVoid()
                },
                onFailure = { LibraryResult.ofError(SessionError.ERROR_IO) },
            )
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceScope.future {
            val parent = CarBrowseTree.searchNodeId(query)
            val songs = carSearch(query).getOrDefault(emptyList())
            LibraryResult.ofItemList(
                ImmutableList.copyOf(pageOf(songs, page, pageSize).map { playable(parent, it) }),
                params,
            )
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceScope.future {
            val children: List<MediaItem> = when (val node = CarBrowseTree.nodeOf(parentId)) {
                CarBrowseTree.Node.Root -> CarBrowseTree.sections.map { folder(it.id, it.title) }
                is CarBrowseTree.Node.SectionNode -> if (node.key == "playlists") {
                    library.playlists.first().map { folder(CarBrowseTree.playlistNodeId(it.id), it.name) }
                } else {
                    songsIn(parentId).map { playable(parentId, it) }
                }
                is CarBrowseTree.Node.PlaylistNode -> songsIn(parentId).map { playable(parentId, it) }
                null -> emptyList()
            }
            LibraryResult.ofItemList(ImmutableList.copyOf(pageOf(children, page, pageSize)), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = serviceScope.future {
            val song = library.song(CarBrowseTree.parse(mediaId).second)
            if (song != null) {
                LibraryResult.ofItem(mediaItemFor(song), null)
            } else {
                LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }
        }

        /**
         * A tap on a song in the car. It arrives as one bare id; this turns it
         * into the whole list it was tapped in, starting at that song, so the
         * car keeps playing the list instead of stopping after one track.
         */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val single = mediaItems.singleOrNull()
            // "Hey Google, play Arijit Singh on Mero": no id at all, only
            // the words. Without this the default found nothing to play and
            // the car sat silent.
            val spoken = single?.requestMetadata?.searchQuery
            if (spoken != null && single.localConfiguration == null) {
                return serviceScope.future { playFromVoice(spoken) }
            }
            val parsed = single?.let { CarBrowseTree.parse(it.mediaId) }
            // Items that already carry an address came from the app itself —
            // leave those exactly as they are.
            if (single == null || parsed?.first == null || single.localConfiguration != null) {
                return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
            }
            val (parent, songId) = parsed
            return serviceScope.future {
                // A search result in the car: that song, then music like it,
                // the same as tapping a search result on the phone.
                if (CarBrowseTree.searchQueryOf(parent!!) != null) {
                    val picked = songsIn(parent).firstOrNull { it.id == songId }
                        ?: error("That song is no longer in the results")
                    val similar = radio.radioFor(picked.id, library.taste()).getOrNull().orEmpty()
                    return@future MediaSession.MediaItemsWithStartPosition(
                        (listOf(picked) + similar).map(::mediaItemFor),
                        0,
                        startPositionMs,
                    )
                }
                val list = songsIn(parent)
                val at = list.indexOfFirst { it.id == songId }
                if (at < 0) error("That song is no longer in this list")
                MediaSession.MediaItemsWithStartPosition(list.map(::mediaItemFor), at, startPositionMs)
            }
        }

        /** "Add to queue" from the car: fill in where each song actually is. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = serviceScope.future {
            mediaItems.mapNotNull { item ->
                val spoken = item.requestMetadata.searchQuery
                if (item.localConfiguration != null) {
                    item
                } else if (spoken != null) {
                    carSearch(spoken).getOrNull()?.firstOrNull()?.let(::mediaItemFor)
                } else {
                    library.song(CarBrowseTree.parse(item.mediaId).second)?.let(::mediaItemFor)
                }
            }.toMutableList()
        }
    }

    private suspend fun carSearch(query: String): Result<List<Song>> {
        lastCarSearch?.let { (q, songs) -> if (q == query) return Result.success(songs) }
        return search.search(query).onSuccess { lastCarSearch = query to it }
    }

    /**
     * A spoken request. "Play music on Mero", with nothing after it, means
     * carry on: the saved queue where it stopped, or liked songs shuffled if
     * there is no queue. Anything else is a search, played from the top.
     */
    private suspend fun playFromVoice(query: String): MediaSession.MediaItemsWithStartPosition {
        if (query.isBlank()) {
            resumeQueue(library, settings)?.let { resume ->
                return MediaSession.MediaItemsWithStartPosition(resume.songs.map(::mediaItemFor), 0, resume.positionMs)
            }
            val liked = library.liked.first().shuffled()
            if (liked.isEmpty()) error("Nothing saved to play yet")
            return MediaSession.MediaItemsWithStartPosition(liked.map(::mediaItemFor), 0, C.TIME_UNSET)
        }
        val songs = carSearch(query).getOrThrow()
        val first = songs.firstOrNull() ?: error("Nothing found for " + query)
        // "Play Kesariya" means Kesariya and then music like it, not eighty
        // search results for the word. Search results only if radio fails.
        val similar = radio.radioFor(first.id, library.taste()).getOrNull().orEmpty()
        val queue = listOf(first) + similar.ifEmpty { songs.drop(1) }
        return MediaSession.MediaItemsWithStartPosition(queue.map(::mediaItemFor), 0, C.TIME_UNSET)
    }

    private suspend fun songsIn(parentId: String): List<Song> {
        CarBrowseTree.searchQueryOf(parentId)?.let { return carSearch(it).getOrDefault(emptyList()) }
        return when (val node = CarBrowseTree.nodeOf(parentId)) {
            is CarBrowseTree.Node.SectionNode -> when (node.key) {
                "recent" -> library.recentlyPlayed.first()
                "liked" -> sorted("liked", library.liked.first(), SongOrder.NewestFirst)
                "phone" -> library.onDevice.first()
                "downloads" -> sorted("downloads", library.downloads.first(), SongOrder.NewestFirst)
                else -> emptyList()
            }
            is CarBrowseTree.Node.PlaylistNode ->
                sorted(node.playlistId, library.playlistSongs(node.playlistId).first(), SongOrder.OldestFirst)
            else -> emptyList()
        }
    }

    /** The order the person chose for this list in the app. */
    private suspend fun sorted(list: String, songs: List<Song>, storedAs: SongOrder): List<Song> =
        songs.inOrder(SongOrder.of(settings.string("sort_" + list, ""), storedAs), storedAs, library.playCounts.first())

    private fun folder(id: String, title: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build(),
        )
        .build()

    /** A song as the car lists it — with the list it sits in folded into its id. */
    private fun playable(parentId: String, song: Song): MediaItem {
        val item = mediaItemFor(song)
        return item.buildUpon()
            .setMediaId(CarBrowseTree.playableId(parentId, song.id))
            .setMediaMetadata(
                item.mediaMetadata.buildUpon()
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .build(),
            )
            .build()
    }
}

/**
 * Makes an explicit skip mean "the next track" even under repeat-one.
 *
 * `Timeline.getNextWindowIndex` returns the *current* index when the repeat
 * mode is ONE, so `seekToNext` replays the track instead of advancing. That is
 * the behaviour auto-advance wants — it is what makes repeat-one repeat — but
 * it is not what a person pressing next means, and it left the next button
 * dead whenever repeat-one was on, in the app and in the notification alike.
 *
 * Wrapping the player rather than fixing the button: the notification, lock
 * screen, headset and car controls all call the player directly and never see
 * the app's own handlers.
 *
 * Repeat-one is restored immediately, so it still governs the thing it should:
 * what happens when the track ends on its own.
 */
private class SkipIgnoresRepeatOne(player: Player, private val beforePlay: () -> Unit) : ForwardingPlayer(player) {

    private val listeners = java.util.concurrent.CopyOnWriteArraySet<Player.Listener>()

    /** Said in place of the artist while music is shared. */
    var together: String? = null
        set(value) {
            if (field == value) return
            field = value
            listeners.forEach { it.onMediaMetadataChanged(mediaMetadata) }
        }

    override fun addListener(listener: Player.Listener) { listeners += listener; super.addListener(listener) }
    override fun removeListener(listener: Player.Listener) { listeners -= listener; super.removeListener(listener) }
    override fun getMediaMetadata() = super.getMediaMetadata().let { m -> together?.let { m.buildUpon().setArtist(it).build() } ?: m }

    // Every play button (app, notification, headset, car) comes through here.
    override fun play() {
        beforePlay()
        super.play()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) beforePlay()
        super.setPlayWhenReady(playWhenReady)
    }

    private inline fun ignoringRepeatOne(block: () -> Unit) {
        val original = repeatMode
        if (original == Player.REPEAT_MODE_ONE) repeatMode = Player.REPEAT_MODE_ALL
        try {
            block()
        } finally {
            if (original == Player.REPEAT_MODE_ONE) repeatMode = original
        }
    }

    override fun seekToNext() = ignoringRepeatOne { super.seekToNext() }

    override fun seekToNextMediaItem() = ignoringRepeatOne { super.seekToNextMediaItem() }

    override fun seekToPrevious() = ignoringRepeatOne { super.seekToPrevious() }

    override fun seekToPreviousMediaItem() = ignoringRepeatOne { super.seekToPreviousMediaItem() }

    // hasNext/hasPrevious are what enable the notification buttons, and they
    // consult the same repeat-aware calculation.
    override fun hasNextMediaItem(): Boolean {
        if (repeatMode == Player.REPEAT_MODE_ONE) return currentMediaItemIndex < mediaItemCount - 1
        return super.hasNextMediaItem()
    }

    override fun hasPreviousMediaItem(): Boolean {
        if (repeatMode == Player.REPEAT_MODE_ONE) return currentMediaItemIndex > 0
        return super.hasPreviousMediaItem()
    }
}

/** The key Android Auto reads off the root to decide whether to show search. */
private const val SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"

/** Settings > Audio > "Resume after other audio"; the key the UI's toggle map uses. */
const val RESUME_AFTER_TOGGLE = "resumeafter"

/** A move-on within this much of a song's start counts as a skip... */
private const val SKIP_WINDOW_MS = 30_000L

/** ...once it has actually played this much; before that it was still loading. */
private const val SKIP_MIN_MS = 1_000L
