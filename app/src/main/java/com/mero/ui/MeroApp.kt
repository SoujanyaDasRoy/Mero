package com.mero.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.draw.drawBehind
import com.mero.ui.components.Motion
import com.mero.ui.components.SlidingSheet
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.PhoneAndroid
import com.mero.playback.wants
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import com.mero.ui.components.BottomScrim
import com.mero.ui.components.backdropSource
import com.mero.ui.components.drawSongGlow
import com.mero.ui.components.glass
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import com.mero.data.SongOrder
import com.mero.data.inOrder
import com.mero.data.friends.together
import com.mero.data.release
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.mero.MeroApplication
import com.mero.data.EqPresets
import com.mero.data.CodecPreference
import com.mero.data.HomeSection
import com.mero.data.MERO_SOURCE_URL
import com.mero.data.SettingsStore
import com.mero.data.runCatchingCancellable
import com.mero.data.UpdateState
import com.mero.playback.OutputRoute
import com.mero.data.titleCase
import kotlinx.coroutines.sync.withPermit
import com.mero.domain.RepeatMode
import com.mero.domain.SearchItem
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import com.mero.domain.asClock
import com.mero.domain.SearchResultType
import com.mero.domain.Song
import com.mero.playback.MediaCache
import com.mero.playback.PlayerConnection
import com.mero.playback.mediaItemFor
import com.mero.ui.equalizer.EqualizerScreen
import com.mero.ui.artist.ArtistScreen
import com.mero.ui.collection.CollectionScreen
import com.mero.ui.playlist.AddSongsScreen
import com.mero.ui.home.HomeScreen
import com.mero.ui.library.LibraryScreen
import com.mero.ui.player.LyricsSheet
import com.mero.ui.player.MiniPlayer
import com.mero.ui.player.NowPlayingScreen
import com.mero.ui.player.PlayerActions
import com.mero.ui.player.PlayerUi
import com.mero.ui.player.PlayerVariant
import com.mero.ui.player.PositionSec
import com.mero.ui.player.QueueSheet
import com.mero.ui.player.SleepTimerSheet
import com.mero.ui.components.NameDialog
import com.mero.ui.components.SongMenuSheet
import com.mero.ui.playlist.AddToPlaylistSheet
import com.mero.data.ImportSource
import com.mero.data.importSourceOf
import com.mero.ui.playlist.ImportScreen
import com.mero.ui.playlist.ImportState
import com.mero.ui.playlist.PlaylistDetailScreen
import com.mero.ui.search.SearchScreen
import com.mero.ui.settings.SettingsScreen
import com.mero.ui.theme.MeroAccent
import com.mero.ui.theme.ThemeMode
import com.mero.ui.theme.MeroTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/* ---- Navigation destinations. Browse screens only — the player is never one. ---- */

@Serializable object Home
@Serializable object SearchRoute
@Serializable object Library
@Serializable object Equalizer
@Serializable object SettingsRoute
@Serializable object ImportRoute
@Serializable object FriendsRoute
@Serializable data class PlaylistRoute(val playlistId: String)
@Serializable data class SmartPlaylistRoute(val playlistId: String)
@Serializable data class ArtistRoute(val artistId: String)
@Serializable data class AddSongsRoute(val playlistId: String)

/**
 * An album or a remote playlist, opened rather than played.
 *
 * [kind] decides which endpoint fetches the tracks; the title and artwork come
 * along so the header can be drawn before the tracks arrive.
 */
@Serializable data class CollectionRoute(
    val browseId: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String? = null,
    val kind: String = "album",
)

@Composable
fun MeroApp(
    /** A file another app asked Mero to open, or null. */
    openedAudio: kotlinx.coroutines.flow.StateFlow<android.net.Uri?>? = null,
    onOpenedHandled: () -> Unit = {},
    /** The id of a song a tapped reminder asked to play, or null. */
    remindedSong: kotlinx.coroutines.flow.StateFlow<String?>? = null,
    onRemindedHandled: () -> Unit = {},
    /** True when the update notification was tapped. */
    openUpdate: kotlinx.coroutines.flow.StateFlow<Boolean>? = null,
    onOpenUpdateHandled: () -> Unit = {},
    /** A friend whose notification said Join. */
    joinFriend: kotlinx.coroutines.flow.StateFlow<Long?>? = null,
    onJoinFriendHandled: () -> Unit = {},
) {
    val appContext = LocalContext.current.applicationContext
    // UI-layer state only. Replaced by PlayerConnection over a MediaController in
    // M2 — see docs/architecture.md, "Playback state is not screen state".
    val settings = remember(LocalContext.current) { SettingsStore(appContext) }
    var accent by remember {
        mutableStateOf(
            runCatching { MeroAccent.valueOf(settings.string(SettingsStore.ACCENT, MeroAccent.Violet.name)) }
                .getOrDefault(MeroAccent.Violet),
        )
    }
    var toggles by remember { mutableStateOf(settings.toggles(TOGGLE_DEFAULTS)) }
    var themeMode by remember { mutableStateOf(readThemeMode(settings)) }
    var displayName by remember { mutableStateOf(settings.string(SettingsStore.DISPLAY_NAME, "")) }
    var askingName by remember { mutableStateOf(false) }
    var askingRestore by remember { mutableStateOf(false) }

    // Resolved once, here, because three places need the answer: the theme
    // itself, the status-bar icons inside it, and the Pure black switch, which
    // has nothing to do when the app is light however it got that way.
    val darkMode = when (themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }

    MeroTheme(
        accent = accent,
        dynamicColor = toggles["dynamic"] == true,
        amoled = toggles["amoled"] == true,
        darkMode = darkMode,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.mero.ui.components.LocalGlass provides (toggles["glass"] == true)) {
        var splashDone by remember { mutableStateOf(false) }

        // The background is painted edge to edge and the inset padding applied
        // to the content inside it — not to the Surface itself.
        //
        // Padding the Surface left it not painting behind the status bar, so
        // what showed there was `android:windowBackground`, a hardcoded #141218
        // that knows nothing about the theme. In light mode that was a black
        // band across the top of a cream app, and the dark status icons sitting
        // on it were invisible.
        Surface(
            Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            // The splash is full-bleed; everything after it sits inside the system bars.
            Box(if (splashDone) Modifier.windowInsetsPadding(WindowInsets.systemBars) else Modifier) {
            if (!splashDone) {
                MeroSplash(onFinished = { splashDone = true })
                return@Box
            }
            // Asked once, after the splash rather than over it, and only if it
            // has never been asked before — skipping counts as an answer.
            LaunchedEffect(splashDone) {
                if (!splashDone) return@LaunchedEffect
                // A reinstall starts empty: offer the old library back before anything else.
                val library = (appContext as MeroApplication).container.libraryRepository
                val fresh = !settings.boolean(SettingsStore.ASKED_RESTORE, false) &&
                    library.liked.first().isEmpty() &&
                    library.mostPlayed.first().isEmpty() &&
                    library.playlists.first().isEmpty()
                if (fresh) {
                    askingRestore = true
                } else if (!settings.boolean(SettingsStore.ASKED_NAME, false)) {
                    askingName = true
                }
            }
            if (askingRestore) {
                com.mero.ui.settings.FirstRunRestoreDialog(
                    onDone = {
                        askingRestore = false
                        settings.putBoolean(SettingsStore.ASKED_RESTORE, true)
                        if (!settings.boolean(SettingsStore.ASKED_NAME, false)) askingName = true
                    },
                )
            }
            if (askingName) {
                NameDialog(
                    initial = displayName,
                    onDismiss = {
                        askingName = false
                        settings.putBoolean(SettingsStore.ASKED_NAME, true)
                    },
                    onSave = { name ->
                        askingName = false
                        displayName = name
                        settings.putString(SettingsStore.DISPLAY_NAME, name)
                        settings.putBoolean(SettingsStore.ASKED_NAME, true)
                    },
                )
            }

            MeroContent(
                openedAudio = openedAudio,
                onOpenedHandled = onOpenedHandled,
                remindedSong = remindedSong,
                onRemindedHandled = onRemindedHandled,
                openUpdate = openUpdate,
                onOpenUpdateHandled = onOpenUpdateHandled,
                joinFriend = joinFriend,
                onJoinFriendHandled = onJoinFriendHandled,
                nameDialogOpen = askingName || askingRestore || !settings.boolean(SettingsStore.ASKED_NAME, false),
                accent = accent,
                displayName = displayName,
                onEditName = { askingName = true },
                onAccentChange = { accent = it; settings.putString(SettingsStore.ACCENT, it.name) },
                themeMode = themeMode,
                onThemeModeChange = {
                    themeMode = it
                    settings.putString(SettingsStore.THEME_MODE, it.name)
                },
                darkInEffect = darkMode,
                toggles = toggles,
                onToggle = { key, value ->
                    val updated = when {
                        key == "infinite" && value ->
                            toggles + ("infinite" to true) + ("autopause" to false)
                        key == "autopause" && value && toggles["infinite"] == true ->
                            toggles + ("autopause" to false)
                        else -> toggles + (key to value)
                    }
                    // Persist every key the rule touched, not just the tapped
                    // one: turning infinite playback on also clears autopause,
                    // and that consequence has to survive a restart too.
                    updated.forEach { (k, v) ->
                        if (toggles[k] != v) settings.putToggle(k, v)
                    }
                    toggles = updated
                    if (key == "infinite" && value) (appContext.applicationContext as com.mero.MeroApplication).container.queueNews.tryEmit(Unit)
                },
            )
            }
        }
        }
    }
}

@Composable
private fun MeroContent(
    openedAudio: kotlinx.coroutines.flow.StateFlow<android.net.Uri?>?,
    onOpenedHandled: () -> Unit,
    remindedSong: kotlinx.coroutines.flow.StateFlow<String?>?,
    onRemindedHandled: () -> Unit,
    openUpdate: kotlinx.coroutines.flow.StateFlow<Boolean>?,
    onOpenUpdateHandled: () -> Unit,
    joinFriend: kotlinx.coroutines.flow.StateFlow<Long?>?,
    onJoinFriendHandled: () -> Unit,
    /** The first-launch name question is on screen; hold other prompts. */
    nameDialogOpen: Boolean,
    accent: MeroAccent,
    displayName: String,
    onEditName: () -> Unit,
    onAccentChange: (MeroAccent) -> Unit,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    darkInEffect: Boolean,
    toggles: Map<String, Boolean>,
    onToggle: (String, Boolean) -> Unit,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination

    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val container = remember { (context.applicationContext as MeroApplication).container }
    val connection = remember { PlayerConnection() }
    val qualityPrefs = remember {
        context.getSharedPreferences("quality", android.content.Context.MODE_PRIVATE)
    }
    var streamCodec by remember {
        mutableStateOf(
            runCatching { CodecPreference.valueOf(qualityPrefs.getString("stream", CodecPreference.OPUS.name)!!) }
                .getOrDefault(CodecPreference.OPUS),
        )
    }
    var downloadCodec by remember {
        mutableStateOf(
            runCatching { CodecPreference.valueOf(qualityPrefs.getString("download", CodecPreference.OPUS.name)!!) }
                .getOrDefault(CodecPreference.OPUS),
        )
    }
    LaunchedEffect(streamCodec) { container.streamRepository.setCodecPreference(streamCodec) }
    val downloadPrefs = remember {
        context.getSharedPreferences("downloads", android.content.Context.MODE_PRIVATE)
    }
    var downloadFolderUri by remember {
        mutableStateOf(downloadPrefs.getString("folder", null))
    }
    var downloadFolderUris by remember {
        mutableStateOf(downloadPrefs.getStringSet("folders", emptySet()).orEmpty())
    }
    var folderError by remember { mutableStateOf<String?>(null) }

    /** Which playlist the image being picked is for. */
    var coverTarget by remember { mutableStateOf<String?>(null) }
    val coverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { picked ->
        val playlistId = coverTarget ?: return@rememberLauncherForActivityResult
        coverTarget = null
        if (picked == null) return@rememberLauncherForActivityResult
        // A copy in Mero's own storage, not the picker's URI: that one can lapse or point at a photo
        // that is later deleted, and could never go into a backup or a share.
        scope.launch {
            val saved = withContext(Dispatchers.IO) { com.mero.data.PlaylistCovers.save(context, playlistId, picked) }
            if (saved == null) {
                android.widget.Toast.makeText(context, "Couldn't use that picture", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                container.libraryRepository.setPlaylistCover(playlistId, saved)
                // A group playlist's members get the new cover on their next sync (no-op otherwise).
                container.groupSync.pushCover(playlistId)
            }
        }
    }
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            downloadFolderUri = uri.toString()
            downloadFolderUris = downloadFolderUris + uri.toString()
            downloadPrefs.edit()
                .putString("folder", downloadFolderUri)
                .putStringSet("folders", downloadFolderUris)
                .apply()
            folderError = null
        } else {
            // Cancelling is silent, but Android also returns null when it
            // refused the folder — the root of storage and Download itself are
            // both blocked, and its own message ("choose another folder") does
            // not say which folders are allowed.
            folderError = "Android blocks the top level of storage and the " +
                "Download folder. Pick or make a folder inside Music."
        }
    }
    val resolved by container.streamRepository.lastResolved.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { connection.connect(context) }

    val library = container.libraryRepository
    val audioEffects = container.audioEffects
    val likedSongs by library.liked.collectAsStateWithLifecycle(emptyList())
    val recentlyPlayed by library.recentlyPlayed.collectAsStateWithLifecycle(emptyList())
    val mostPlayed by library.mostPlayed.collectAsStateWithLifecycle(emptyList())
    val persistedQueue by library.queue.collectAsStateWithLifecycle(emptyList())
    val playlists by library.playlists.collectAsStateWithLifecycle(emptyList())
    val smartPlaylists by library.smartPlaylists.collectAsStateWithLifecycle(emptyList())
    val downloadedSongs by library.downloads.collectAsStateWithLifecycle(emptyList())
    val onDeviceSongs by library.onDevice.collectAsStateWithLifecycle(emptyList())
    val sleepRemaining by container.sleepTimer.remainingSec.collectAsStateWithLifecycle(null)
    val sleepAfterTrack by container.sleepTimer.stopAfterTrack.collectAsStateWithLifecycle(false)

    val updates = container.updateRepository
    val updateState by updates.state.collectAsStateWithLifecycle()
    // One quiet check per cold start. It says nothing unless there is
    // something to say — see UpdateRepository.check.
    // Every time Mero comes to the front (the first time included); the repository spaces repeats out.
    val updateScope = rememberCoroutineScope()
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        updateScope.launch {
            updates.check()
            updates.fetchInBackground()
        }
    }
    // The pill across the top is put off per version: a newer one brings it back.
    var putOff by rememberSaveable { mutableStateOf<String?>(null) }
    var updateSheet by rememberSaveable { mutableStateOf(false) }
    var whatsNew by remember { mutableStateOf<com.mero.data.Release?>(null) }
    // In the app's own scope: a download must outlive the button that began it.
    fun downloadUpdate() { updateState.release()?.let { updateScope.launch { updates.download(it) } } }
    fun installUpdate() { (updateState as? UpdateState.Downloaded)?.let { updates.install(it.uri) } }
    if (updateSheet) {
        com.mero.ui.components.UpdateSheet(
            state = updateState,
            onDownload = ::downloadUpdate,
            onInstall = ::installUpdate,
            onStartOver = { updateState.release()?.let { updateScope.launch { updates.startOver(it) } } },
            onLater = { putOff = updateState.release()?.versionName },
            onClosed = { updateSheet = false },
        )
    }
    whatsNew?.let { com.mero.ui.components.WhatsNewSheet(it) { whatsNew = null } }

    DisposableEffect(Unit) { onDispose { connection.release() } }

    var current by remember { mutableStateOf<Song?>(null) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    // Held as state objects rather than `by` delegates on purpose. The ticker
    // writes these twice a second; if MeroApp *read* them while composing, its
    // scope — which is the whole app — would be invalidated at 2Hz. Everything
    // downstream takes `() -> Int`, so the read happens in the seek bar.
    val playerDuration = remember { mutableIntStateOf(0) }
    val position = remember { mutableIntStateOf(0) }
    val positionOf: PositionSec = remember { { position.intValue } }
    val playerSheet = com.mero.ui.player.rememberPlayerSheet(androidx.compose.ui.platform.LocalDensity.current)
    var expanded by playerSheet::opened
    var overlay by remember { mutableStateOf<String?>(null) }
    // Friends and Listen Along (docs/superpowers/plans/2026-12-12-friends-and-listen-along.md).
    val friends = container.friends
    val shared by friends.shared.collectAsStateWithLifecycle()
    val friendsOverview by friends.overview.collectAsStateWithLifecycle()
    var pendingFriendCode by remember { mutableStateOf<String?>(null) }
    var liked by remember { mutableStateOf(false) }
    var shuffle by remember { mutableStateOf(false) }
    var repeat by remember { mutableStateOf(RepeatMode.Off) }
    var queue by remember { mutableStateOf(emptyList<Song>()) }
    val snackbars = remember { SnackbarHostState() }

    /**
     * Confirms an action that changes something off-screen.
     *
     * "Add to queue" appends to the end of a queue that is usually already
     * twenty tracks long, so nothing on screen moves and the song is often one
     * that appears in the list anyway. It worked; it just looked exactly like
     * it had not.
     */
    fun say(message: String) {
        scope.launch {
            snackbars.currentSnackbarData?.dismiss()
            snackbars.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }

    // The one update moment worth interrupting for: one that actually landed.
    // Consumed, so it is said once and not on every recomposition.
    LaunchedEffect(Unit) {
        val version = updates.consumeJustInstalled() ?: return@LaunchedEffect
        whatsNew = updates.installedRelease()
        if (whatsNew == null) say("Updated to Mero $version")
    }
    // MediaItem only carries ids and display metadata, so the domain objects
    // the UI needs are looked up by the id the player reports back.
    var songsById by remember { mutableStateOf(emptyMap<String, Song>()) }
    var playerVariant by remember {
        mutableStateOf(
            runCatching {
                PlayerVariant.valueOf(
                    container.settings.string(SettingsStore.PLAYER_VARIANT, PlayerVariant.Standard.name),
                )
            }.getOrDefault(PlayerVariant.Standard),
        )
    }

    var query by remember { mutableStateOf("") }
    var searchTab by remember { mutableStateOf("Songs") }
    val recentStore = remember { com.mero.ui.search.RecentResults(context) }
    var recentResults by remember { mutableStateOf(recentStore.load()) }
    fun rememberResult(item: SearchItem) {
        recentResults = com.mero.ui.search.withRecentResult(recentResults, item)
        recentStore.save(recentResults)
    }

    /**
     * When the search box was last touched.
     *
     * A query is worth keeping while you flick between tabs — you were part way
     * through something. It is not worth keeping an hour later, after a whole
     * album has played: coming back to Search and finding what you typed before
     * lunch still sitting there, with its results, is just something to clear
     * before you can start.
     */
    var lastSearchAt by remember { mutableLongStateOf(0L) }
    var libraryTab by remember { mutableStateOf("Playlists") }
    /** Set when a full screen was opened from the expanded player. */
    var cameFromPlayer by remember { mutableStateOf(false) }
    var homeSections by remember { mutableStateOf(emptyList<HomeSection>()) }
    var personalSections by remember { mutableStateOf(emptyList<HomeSection>()) }
    /** Faces for the idle search screen, resolved from the artists you play. */
    var suggestedArtists by remember { mutableStateOf(emptyList<SearchItem>()) }
    // Search's Browse and Podcasts tiles: a cover for each, looked up when the tile first shows and
    // remembered for a week (TileArt.kt). Which of its covers shows changes by the day.
    var tileInfo by remember {
        mutableStateOf(com.mero.data.TileCache.parse(container.settings.string(TILE_ART_KEY, "")))
    }
    val tileLookups = remember { mutableSetOf<String>() }
    val tileGate = remember { kotlinx.coroutines.sync.Semaphore(3) }
    val tileDay = remember { com.mero.data.today() }
    val needArt: (String) -> Unit = needArt@{ key ->
        if (tileInfo[key]?.isStale(tileDay) == false || !tileLookups.add(key)) return@needArt
        scope.launch {
            tileGate.withPermit {
                val found: Pair<List<String>, List<String>>? =
                    if (key.startsWith(com.mero.ui.search.PODCAST_KEY)) {
                        container.podcastRepository.search(key.removePrefix(com.mero.ui.search.PODCAST_KEY))
                            .getOrNull()?.mapNotNull { it.thumbnailUrl }?.take(5)?.let { it to emptyList() }
                    } else {
                        container.homeRepository.sectionsFor(listOf(key.lowercase())).getOrNull()
                            ?.firstOrNull()?.songs
                            ?.let { songs ->
                                songs.mapNotNull { it.thumbnailUrl }.distinct().take(5) to
                                    songs.map { com.mero.data.primaryArtist(it) }.distinct().take(8)
                            }
                    }
                if (found != null && found.first.isNotEmpty()) {
                    tileInfo = tileInfo + (key to com.mero.data.TileInfo(tileDay, found.first, found.second))
                    container.settings.putString(TILE_ART_KEY, com.mero.data.TileCache.encode(tileInfo))
                }
                // Offline or nothing found: left out of the cache, so a later start tries again.
            }
        }
    }
    var homeLoading by remember { mutableStateOf(true) }
    var homeLoadingMore by remember { mutableStateOf(false) }
    var seedQueue by remember { mutableStateOf(emptyList<String>()) }
    var endedTick by remember { mutableIntStateOf(0) }
    var failedTrackId by remember { mutableStateOf<String?>(null) }
    var lyrics by remember { mutableStateOf(com.mero.data.Lyrics(emptyList(), false)) }
    var lyricsLoading by remember { mutableStateOf(false) }
    var lyricsScale by remember { mutableStateOf(container.settings.float(SettingsStore.LYRICS_SCALE, 1f)) }
    var addingToPlaylist by remember { mutableStateOf<Song?>(null) }
    // Every song of an album or playlist page, on its way into one of the person's playlists: (the page's title, its songs).
    var addingAll by remember { mutableStateOf<Pair<String, List<Song>>?>(null) }
    var menuSong by remember { mutableStateOf<Song?>(null) }
    /** The playlist the open song menu was opened from, if any: it gets a "Remove from this playlist" row. */
    var menuFrom by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(menuSong) { if (menuSong == null) menuFrom = null }
    var importUrl by remember { mutableStateOf("") }
    var importState by remember { mutableStateOf<ImportState>(ImportState.Idle) }
    /** The same, with a way back. */
    fun sayWithUndo(message: String, undo: () -> Unit) {
        scope.launch {
            snackbars.currentSnackbarData?.dismiss()
            if (snackbars.showSnackbar(message, "Undo", duration = SnackbarDuration.Long) == androidx.compose.material3.SnackbarResult.ActionPerformed) undo()
        }
    }

    fun toast(text: String) {
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    }

    fun playlistName(id: String) = playlists.firstOrNull { it.id == id }?.name ?: "playlist"

    // A sync that brought friends' songs says so, wherever it was started from.
    LaunchedEffect(Unit) {
        container.groupSync.arrivals.collect { (name, n) ->
            toast(name + ": " + n + if (n == 1) " new song" else " new songs")
        }
    }

    // Covers picked before 1.13.2 are the picker's URIs; take a copy of each so they survive and can be shared.
    LaunchedEffect(playlists) {
        playlists.filter { it.coverUri?.startsWith("content:") == true }.forEach { p ->
            val saved = withContext(Dispatchers.IO) {
                com.mero.data.PlaylistCovers.save(context, p.id, android.net.Uri.parse(p.coverUri))
            }
            if (saved != null) library.setPlaylistCover(p.id, saved)
        }
    }

    /** Adds one song and says what happened, in Android's own small pop-up. */
    fun addSongTo(playlistId: String, song: Song) {
        scope.launch {
            val name = playlistName(playlistId)
            toast(if (library.addToPlaylist(playlistId, song)) "Added to $name" else "Already in $name")
        }
    }

    /**
     * Where files picked from the phone should go: a playlist id, or null for
     * just the library. Kept outside the launcher because the result arrives
     * in a callback that knows nothing about who asked.
     */
    var phonePickTarget by remember { mutableStateOf<String?>(null) }
    val customIcon by remember { com.mero.ui.settings.CustomIcon.icon(context) }.collectAsStateWithLifecycle()
    val customLogo = remember(customIcon) { customIcon?.asImageBitmap() }

    var batteryUnrestricted by remember {
        mutableStateOf(com.mero.playback.BatteryExemption.isExempt(context))
    }
    // Rechecked on return: the dialog reports nothing useful as a result, and
    // the list screen reports nothing at all.
    val batteryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { batteryUnrestricted = com.mero.playback.BatteryExemption.isExempt(context) }

    fun requestBatteryExemption() {
        // Already exempt: the list, which is where it can be undone.
        if (batteryUnrestricted) {
            runCatching { batteryLauncher.launch(com.mero.playback.BatteryExemption.listIntent()) }
            return
        }
        val direct = com.mero.playback.BatteryExemption.requestIntent(context)
        runCatching { batteryLauncher.launch(direct) }
            .recoverCatching { batteryLauncher.launch(com.mero.playback.BatteryExemption.listIntent()) }
    }

    val phonePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { picked ->
        val target = phonePickTarget
        phonePickTarget = null
        if (picked.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val songs = picked.map { com.mero.data.LocalAudio.songFrom(context, it) }
            container.libraryRepository.saveSongs(songs)
            val added = if (target != null) container.libraryRepository.addToPlaylist(target, songs) else songs.size
            toast(
                added.toString() + (if (added == 1) " song" else " songs") +
                    if (target != null) " added to ${playlistName(target)}" else " added from your phone",
            )
        }
    }

    fun pickFromPhone(playlistId: String?) {
        phonePickTarget = playlistId
        // audio/* only: the picker then shows music, not every PDF and photo.
        phonePicker.launch(arrayOf("audio/*"))
    }

    // Any touch anywhere counts as "still listening" for the inactivity pause.
    var lastInteractionMs by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    fun markInteraction() {
        lastInteractionMs = android.os.SystemClock.elapsedRealtime()
    }
    var playSource by remember { mutableStateOf("Mero") }

    // Same slice LibraryScreen shows, so tapping a row queues its siblings.
    val playCounts by library.playCounts.collectAsStateWithLifecycle(emptyMap())
    // Each collection and playlist remembers its own order. Playing it follows what is shown.
    var likedOrder by remember {
        mutableStateOf(SongOrder.of(container.settings.string("sort_liked", ""), SongOrder.NewestFirst))
    }
    var downloadOrder by remember {
        mutableStateOf(SongOrder.of(container.settings.string("sort_downloads", ""), SongOrder.NewestFirst))
    }
    val likedShown = remember(likedSongs, likedOrder, playCounts) { likedSongs.inOrder(likedOrder, SongOrder.NewestFirst, playCounts) }
    val downloadsShown = remember(downloadedSongs, downloadOrder, playCounts) {
        downloadedSongs.inOrder(downloadOrder, SongOrder.NewestFirst, playCounts)
    }
    val librarySongs = when (libraryTab) {
        "Recent" -> recentlyPlayed
        "Most played" -> mostPlayed
        "Downloads" -> downloadsShown
        "On this phone" -> onDeviceSongs
        else -> likedShown
    }
    var homeError by remember { mutableStateOf<String?>(null) }
    var hapticIntensity by remember {
        mutableStateOf(container.settings.float("haptics", 0f))
            .also { container.beatHaptics.setIntensity(it.value) }
    }
    var crossfeed by remember {
        mutableStateOf(container.settings.float("crossfeed", 0f))
            .also { audioEffects.setCrossfeed(it.value) }
    }
    // ExoPlayer resamples natively, so this is a setting rather than a stage.
    var playbackSpeed by remember { mutableStateOf(container.settings.float(SettingsStore.PLAYBACK_SPEED, 1f)) }
    var eqEnabled by remember { mutableStateOf(audioEffects.enabled) }
    // The equalizer belongs to the output it was dialled in for. A curve that
    // rescues the phone speaker sounds bloated on headphones, so each route
    // keeps its own and they swap over when the output does.
    val outputRoute by container.outputRoute.route.collectAsStateWithLifecycle()
    val outputDevice by container.outputRoute.device.collectAsStateWithLifecycle()
    var routeOverride by remember {
        mutableStateOf(
            container.settings.string(SettingsStore.ROUTE_OVERRIDE, "")
                .takeIf { it.isNotBlank() }
                ?.let { name -> runCatching { OutputRoute.valueOf(name) }.getOrNull() },
        )
    }
    LaunchedEffect(routeOverride) { container.outputRoute.setOverride(routeOverride) }
    var preset by remember { mutableStateOf(EqPresets.DEFAULT) }
    var bands by remember { mutableStateOf(audioEffects.bands) }
    var selectedBand by remember { mutableIntStateOf(5) }
    var preamp by remember { mutableStateOf(audioEffects.preamp) }

    LaunchedEffect(outputRoute) {
        val store = container.settings
        val key = outputRoute.key
        preset = store.string(SettingsStore.presetKey(key), EqPresets.DEFAULT)
        audioEffects.loadRoute(store, key)
        bands = audioEffects.bands
        preamp = audioEffects.preamp
    }

    /** With Match loudness on, the preamp follows the curve (EqDesign.autoPreampDb). */
    fun autoLevel() {
        if (toggles["eqmatch"] != true) return
        val db = com.mero.playback.EqDesign.autoPreampDb(bands)
        preamp = ((db + 12) / 24).toFloat().coerceIn(0f, 1f)
        audioEffects.setPreamp(preamp)
    }

    fun saveEq() {
        val store = container.settings
        val key = outputRoute.key
        store.putString(SettingsStore.presetKey(key), preset)
        store.putString(SettingsStore.bandsKey(key), com.mero.playback.encodeBands(bands))
        store.putFloat(SettingsStore.preampKey(key), preamp)
    }

    // An AutoEq / Equalizer APO profile chosen from the phone's files, loaded into the bands (EqDesign).
    val eqImporter = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { picked ->
        if (picked == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(picked)?.use { it.bufferedReader().readText().take(200_000) } }.getOrNull()
            }
            val profile = text?.let { com.mero.playback.EqDesign.parse(it) }
            if (profile == null) {
                android.widget.Toast.makeText(context, "That file isn't an equalizer profile", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            bands = com.mero.playback.EqDesign.toBands(profile, bands)
            preset = "Custom"
            audioEffects.setBands(bands)
            autoLevel()
            saveEq()
            android.widget.Toast.makeText(context, "Profile loaded into the equalizer", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Opens one of the bottom bar's own destinations from somewhere else.
     *
     * A plain navigate() pushes a second copy of a tab you may already be on —
     * tapping an artist in the player while Search is showing left two Search
     * entries stacked, so the first back popped one identical screen onto
     * another and looked like it had done nothing. That is the "press back
     * twice" people were hitting. Same rules as the bottom bar: one entry per
     * tab, and the rest of the stack unwound back to Home.
     */
    fun openTab(route: Any) {
        navController.navigate(route) {
            popUpTo(Home) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    /**
     * Opens a tab screen from inside another screen (the gear on Library, the update banner on Home): pushed,
     * so Back returns to where it was opened from. [openTab] is for the bottom bar, where Back goes Home.
     */
    fun openFrom(route: Any) {
        navController.navigate(route) { launchSingleTop = true }
    }

    /** Leaves a screen the player sent us to, putting the player back as it was. */
    fun leaveEqualizer() {
        navController.popBackStack()
        if (cameFromPlayer) {
            cameFromPlayer = false
            expanded = true
        }
    }

    LaunchedEffect(connection.controller) {
        connection.controller?.setPlaybackSpeed(playbackSpeed)
    }

    // Mirrors the real MediaController rather than owning playback state itself —
    // docs/architecture.md, "Playback state is not screen state" (this is the
    // walking-skeleton version of that wrapper; see PlayerConnection's own note).
    DisposableEffect(connection.controller) {
        val controller = connection.controller ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            // playWhenReady, not isPlaying: it flips the instant play/pause is
            // pressed, whereas isPlaying stays false through the (multi-second)
            // extraction + buffering, which made the button look dead.
            //
            // Except when the player has stopped on an error: playWhenReady
            // stays true there, and the button showed pause over silence.
            //
            // And except while a call or another app has silenced it: a tap then
            // plays, so that is what the button says.
            fun wantsToPlay() = controller.playWhenReady && controller.playbackState != Player.STATE_IDLE &&
                controller.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playing = wantsToPlay()
                markInteraction()
            }

            override fun onPlaybackSuppressionReasonChanged(reason: Int) {
                playing = wantsToPlay()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                playing = wantsToPlay()
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED) endedTick++
                if (playbackState == Player.STATE_READY) failedTrackId = null
            }

            // The player owns the queue now, so the UI follows it rather than
            // driving it. Auto-advance, repeat and shuffle all land here.
            override fun onMediaItemTransition(item: androidx.media3.common.MediaItem?, reason: Int) {
                failedTrackId = null
                if (item == null) return
                markInteraction()
                val id = item.mediaId
                current = com.mero.playback.queuedSong(item, songsById)
                position.intValue = 0
                playerDuration.intValue = 0
                // Moving to the next track changes what is "next" without
                // changing the timeline, so onTimelineChanged never fired and
                // Next Up kept listing the song now playing at the top.
                queue = upcomingFrom(controller, songsById)
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                queue = upcomingFrom(controller, songsById)
                // Persist it too. Adding a track through the menu changes the
                // player's timeline and nothing else, so without this the
                // stored queue — the one a headset button resumes from —
                // silently disagreed with what was actually playing.
                scope.launch { library.setQueue(queue) }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                repeat = when (repeatMode) {
                    Player.REPEAT_MODE_ONE -> RepeatMode.One
                    Player.REPEAT_MODE_ALL -> RepeatMode.All
                    else -> RepeatMode.Off
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                shuffle = shuffleModeEnabled
            }

            // Retrying is the service's job (PlaybackRecovery), because it is
            // alive when this screen is not. This only says what is happening —
            // once per outage, not once per retry. Spec §9: visible, and play
            // retries straight away.
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                buffering = false
                playing = false
                val trackId = current?.id ?: return
                if (failedTrackId == trackId) return
                failedTrackId = trackId
                // One message: a failed extraction offline surfaces as a
                // generic source error, so the error code cannot tell a
                // dropped connection from a broken track.
                android.widget.Toast.makeText(
                    context,
                    "Couldn't load that track. Mero will keep trying.",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
        }
        controller.addListener(listener)
        playing = controller.playWhenReady
        buffering = controller.playbackState == Player.STATE_BUFFERING
        onDispose { controller.removeListener(listener) }
    }

    // Every refresh reshuffles the whole seed pool, so the feed is different
    // each time rather than cycling the same shelves.
    fun loadHome() {
        if (homeSections.isEmpty()) {
            homeLoading = true
        }
        val fresh = container.homeRepository.shuffledSeeds()
        val batch = fresh.take(FIRST_BATCH)
        seedQueue = fresh.drop(FIRST_BATCH)
        scope.launch {
            container.homeRepository.sectionsFor(batch, library.taste()).fold(
                onSuccess = { sections ->
                    homeSections = sections
                    homeError = null
                },
                onFailure = { homeError = it.message ?: it.toString() },
            )
            homeLoading = false
        }
    }

    LaunchedEffect(Unit) { container.homeRepository.languages.drop(1).collect { loadHome() } }

    /**
     * The shelves built from this phone's own listening.
     *
     * Kept separate from the genre feed and refreshed on its own, so the feed
     * does not wait on a round trip for them and they can be rebuilt as songs
     * are played without reloading everything underneath.
     */
    fun loadPersonal() {
        if (recentlyPlayed.isEmpty() && mostPlayed.isEmpty()) return
        scope.launch {
            val mine = runCatchingCancellable {
                container.homeRepository.personalSections(
                    recentlyPlayed = recentlyPlayed,
                    mostPlayed = mostPlayed,
                    radio = container.radioRepository,
                    taste = library.taste(seedLimit = 15),
                    stats = library.songStats(),
                )
            }.getOrDefault(emptyList())
            if (mine.isEmpty()) return@launch
            val titles = mine.map { it.title }.toSet()
            personalSections = mine
            homeSections = homeSections.filterNot { it.title in titles }
        }
    }

    // The same play history that drives the home feed also names the artists
    // worth showing a picture of. Resolved once per change rather than every
    // time Search is opened.
    LaunchedEffect(mostPlayed.firstOrNull()?.id, recentlyPlayed.firstOrNull()?.id) {
        // YouTube tracks only: a podcast's "artist" is the show, and searching
        // YouTube for it as a musician returns a stranger's face.
        val history = mostPlayed.ifEmpty { recentlyPlayed }.filter { it.isYouTube }
        // Who to show, and it is two different questions. With a listening
        // history the answer is "the people you play". Without one — a fresh
        // install, which is exactly when the search screen was nothing but
        // coloured rectangles — asking YouTube for the artists behind a few
        // genres gives names people recognise. Reading them off whatever
        // shelves happened to load gives "WA-71" and "Mississippi Blues 58".
        val queries = if (history.isNotEmpty()) {
            com.mero.data.topArtists(history, limit = 8)
        } else {
            container.homeRepository.seeds.take(8)
        }
        if (queries.isEmpty()) return@LaunchedEffect
        val cards = queries.mapNotNull { query ->
            runCatchingCancellable {
                container.searchRepository.searchItems(query, SearchResultType.Artist)
                    .getOrNull()
                    ?.firstOrNull { it.thumbnailUrl != null }
            }.getOrNull()
        }.distinctBy { it.id }
        if (cards.isNotEmpty()) suggestedArtists = cards
    }

    // Rebuilds as songs are played, so the feed follows listening instead of
    // being whatever it was at launch.
    LaunchedEffect(recentlyPlayed.firstOrNull()?.id, mostPlayed.firstOrNull()?.id) {
        loadPersonal()
    }

    fun loadMoreHome() {
        if (homeLoading || homeLoadingMore || seedQueue.isEmpty()) return
        homeLoadingMore = true
        val batch = seedQueue.take(NEXT_BATCH)
        seedQueue = seedQueue.drop(NEXT_BATCH)
        scope.launch {
            container.homeRepository.sectionsFor(batch, library.taste())
                .onSuccess { homeSections = homeSections + it }
            homeLoadingMore = false
        }
    }
    LaunchedEffect(Unit) { loadHome() }


    LaunchedEffect(current?.id, likedSongs) {
        liked = current?.id?.let { id -> likedSongs.any { it.id == id } } == true
    }

    // The DB copy is for surviving a cold start, not for driving playback —
    // the player's timeline is the source of truth while the app is running.
    // Opening Mero after it was closed showed no player at all, as if nothing
    // had ever played. Put back where things stopped — loaded and paused, so
    // one press of play carries on, and nothing starts by itself.
    LaunchedEffect(connection.controller) {
        val c = connection.controller ?: return@LaunchedEffect
        if (c.mediaItemCount > 0) return@LaunchedEffect
        val resume = com.mero.playback.resumeQueue(library, container.settings) ?: return@LaunchedEffect
        if (c.mediaItemCount > 0) return@LaunchedEffect
        songsById = songsById + resume.songs.associateBy { it.id }
        playSource = "Where you left off"
        c.setMediaItems(resume.songs.map(::mediaItemFor), 0, resume.positionMs)
    }

    LaunchedEffect(persistedQueue) {
        if (current == null && queue.isEmpty()) queue = persistedQueue
        songsById = songsById + persistedQueue.associateBy { it.id }
    }

    // Media3 has no continuous position stream — poll while playing, same as any
    // other player UI (system Now Playing, browser <audio> controls, etc).
    LaunchedEffect(playing, current, connection.controller) {
        while (playing && current != null) {
            val c = connection.controller
            position.intValue = ((c?.currentPosition ?: 0L) / 1000).toInt()
            // C.TIME_UNSET shows up as a negative duration until the stream is
            // actually loaded, hence the guard.
            val reported = c?.duration ?: 0L
            if (reported > 0) playerDuration.intValue = (reported / 1000).toInt()
            delay(500)
        }
    }

    /**
     * Playing a track from a list makes that whole list the player's timeline,
     * starting at the tapped track. Everything the player can then do for
     * itself — advance, repeat, shuffle, expose next/previous to the
     * notification and to Bluetooth — it does, instead of the composition
     * re-implementing it.
     */
    fun warmForPlayback(song: Song) {
        scope.launch(Dispatchers.IO) {
            // Resolve the URL ahead of time, but do not partially cache the
            // current track. A 1.5 MB partial span can end around 51 seconds
            // on high-bitrate files and strand playback at that boundary.
            container.streamRepository.prefetch(song.id)
        }
    }

    // Asked once, on the first play: the moment background playback starts to
    // matter, and late enough that the question makes sense. Declined, it is
    // not asked again — Settings keeps the row for changing your mind.
    fun askBatteryOnce() {
        if (container.settings.boolean(SettingsStore.ASKED_BATTERY, false)) return
        container.settings.putBoolean(SettingsStore.ASKED_BATTERY, true)
        if (!batteryUnrestricted) requestBatteryExemption()
    }

    /** While following a friend: the song tapped, and what plays it once the person has said to leave. */
    var ownSong by remember { mutableStateOf<Pair<Song, () -> Unit>?>(null) }
    var leavingForOwn by remember { mutableStateOf(false) }
    fun askedFirst(song: Song, play: () -> Unit): Boolean {
        if (leavingForOwn || friends.overview.value?.following?.accepted != true) return false
        ownSong = song to play
        return true
    }

    fun playFrom(song: Song, context: List<Song>, source: String = playSource) {
        if (askedFirst(song) { playFrom(song, context, source) }) return
        friends.ended.value = null
        friends.liked = source in LIKED_SOURCES
        askBatteryOnce()
        playSource = source
        // The tapped song as given: it may carry a different origin than its copy in the list.
        val list = (if (context.any { it.id == song.id }) context else listOf(song) + context)
            .map { if (it.id == song.id) song else it }
        songsById = songsById + list.associateBy { it.id }
        current = song
        position.intValue = 0
        playerDuration.intValue = 0
        playing = true
        buffering = true
        markInteraction()
        warmForPlayback(song)
        connection.play(list, list.indexOfFirst { it.id == song.id })
        queue = list.drop(list.indexOfFirst { it.id == song.id } + 1)
        // Counted as played by the service when it actually starts playing.
        scope.launch { library.setQueue(queue) }
    }

    /**
     * One song and then music like it, picked for this listener's taste.
     *
     * For a song tapped on its own — a search result, a lyric match — where
     * "the rest of the list" is other search results, which after a lyric or
     * artist search are anything but similar. Albums, playlists and your own
     * lists still play in their own order through [playFrom].
     */
    /** Songs mixes showed lately (Freshness.kt): held back for a week so mixes change from day to day. */
    fun servedSongs(): Map<String, Long> = com.mero.data.Served.parse(container.settings.string(SERVED_KEY, ""))

    fun rememberServed(songs: List<Song>) {
        if (songs.isEmpty()) return
        val text = container.settings.string(SERVED_KEY, "")
        container.settings.putString(SERVED_KEY, com.mero.data.Served.add(text, songs.take(25).map { it.id }, com.mero.data.today()))
    }

    fun friendAct(action: suspend com.mero.data.friends.FriendsApi.(String) -> Unit) {
        scope.launch { friends.act(action)?.let(::say) }
    }

    fun playWithSimilar(song: Song, source: String) {
        // A song tapped on its own was chosen, whatever list it was shown in.
        val picked = song.copy(origin = com.mero.domain.Origin.USER_CHOSE)
        if (askedFirst(song) { playWithSimilar(song, source) }) return
        // A mix (source ends in "Mix") is a list of its own, and holds back what mixes showed this week.
        if (source.endsWith(" Mix") && song.isYouTube) {
            scope.launch {
                val similar = container.radioRepository.radioFor(song.id, library.taste(), servedSongs()).getOrNull().orEmpty().map { it.copy(origin = com.mero.domain.Origin.MIX) }
                rememberServed(similar)
                playFrom(picked, listOf(picked) + similar, source)
            }
            return
        }
        playFrom(picked, listOf(picked), source)
        // Endless play brings the rest (QueueKeeper). With it off, a song tapped on its own still gets one list of music like it.
        if (!song.isYouTube || toggles["infinite"] == true) return
        scope.launch {
            val similar = container.radioRepository.radioFor(song.id, library.taste()).getOrNull().orEmpty()
            val controller = connection.controller ?: return@launch
            // Only if that song is still the one playing: a second tap while
            // this was loading has started something else.
            if (controller.currentMediaItem?.mediaId != song.id || similar.isEmpty()) return@launch
            songsById = songsById + similar.associateBy { it.id }
            connection.addToQueue(similar)
            queue = queue + similar
            library.setQueue(queue)
        }
    }

    /** Whom this person has just left, for the sheet that asks what to play now. */
    var leftHost by remember { mutableStateOf<com.mero.data.friends.Person?>(null) }
    /** The Listening together sheet, the invite over it, and songs going into the shared queue from Search. */
    var togetherOpen by rememberSaveable { mutableStateOf(false) }
    var inviting by rememberSaveable { mutableStateOf(false) }
    var addingSongs by rememberSaveable { mutableStateOf(false) }
    var addedSongs by remember { mutableStateOf(emptySet<String>()) }
    val lost by friends.lost.collectAsStateWithLifecycle()
    val endedWith by friends.ended.collectAsStateWithLifecycle()
    val ownKept by friends.ownKept.collectAsStateWithLifecycle()
    val hostNext by friends.upNext.collectAsStateWithLifecycle()
    val addedBy by friends.addedBy.collectAsStateWithLifecycle()

    fun listenAlongWith(friend: com.mero.data.friends.Friend) {
        leftHost = null
        scope.launch {
            val problem = friends.listenAlong(friend.id)
            if (problem != null) say(problem)
            else if (friends.overview.value?.following?.accepted != true) say("Asked ${friend.name}. You'll start when they say yes.")
        }
    }

    fun shareFriendLink(link: String) = context.startActivity(
        android.content.Intent.createChooser(
            android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_TEXT, "*Add me on Mero*\nSee what I'm playing and join in\n\n$link"),
            "Share your friend link",
        ),
    )

    fun stopListening(id: Long) {
        val f = friends.overview.value?.following
        if (f?.accepted == true && f.host.id == id) leftHost = f.host
        scope.launch { friends.stopListening(id)?.let(::say) }
    }

    val following = friendsOverview?.following
    val together = friendsOverview?.together(shared)
    /** This phone follows, and the friend keeps the controls. */
    val controlled = together?.following == true && shared?.control != true
    LaunchedEffect(together == null) { if (together == null) { togetherOpen = false; addingSongs = false } }
    val joining = joinFriend?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(joining, connection.controller != null) {
        val id = joining ?: return@LaunchedEffect
        if (connection.controller == null) return@LaunchedEffect
        if (friends.overview.value == null) friends.refresh()
        friends.overview.value?.friends?.find { it.id == id }?.let(::listenAlongWith) ?: say("Couldn't reach Mero. Check your connection.")
        onJoinFriendHandled()
    }
    // Saying so when a friend lets this phone listen along, and when it ends.
    var wasFollowing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(friendsOverview?.following?.accepted, friendsOverview?.following?.host?.id) {
        val f = friendsOverview?.following?.takeIf { it.accepted }
        if (f != null && wasFollowing != f.host.name) say("You're listening with ${f.host.name}")
        wasFollowing = f?.host?.name
    }
    /** While following a friend, "play next" and "add to queue" put the song in their queue. */
    fun addToFriend(song: Song): Boolean {
        val host = friends.overview.value?.following?.takeIf { it.accepted }?.host ?: return false
        if (!song.isYouTube) {
            say("${song.title} is only on your phone, so ${host.name} can't hear it")
            return true
        }
        scope.launch { say(friends.want("add", com.mero.data.friends.Queued.of(song)) ?: "${song.title} added to ${host.name}'s queue") }
        return true
    }

    /** A song just hidden: out of what is still to come, and skipped if it is playing. */
    fun takeOut(song: Song) {
        connection.controller?.let { c ->
            for (i in c.mediaItemCount - 1 downTo c.currentMediaItemIndex + 1) {
                if (c.getMediaItemAt(i).mediaId == song.id) c.removeMediaItem(i)
            }
            if (current?.id == song.id) c.seekToNext()
        }
        container.queueNews.tryEmit(Unit)
    }

    // "Play next" with nothing loaded used to drop the song into the empty
    // player as a paused current track while saying it "plays next" — which it
    // never would on its own. With nothing to come after, play it now.
    fun playNext(song: Song) {
        if (addToFriend(song)) return
        // Queuing the song that is playing right after itself would play it twice.
        if (connection.controller?.currentMediaItem?.mediaId == song.id) {
            say(song.title + " is already playing")
            return
        }
        if ((connection.controller?.mediaItemCount ?: 0) == 0) {
            playWithSimilar(song, playSource)
            say("Playing " + song.title)
        } else {
            connection.playNextInQueue(song.copy(origin = com.mero.domain.Origin.USER_CHOSE))
            say(song.title + " plays next")
        }
    }

    // A file opened from another app. Keyed on the controller as well, because
    // a cold start from the Files app gets here before the player has
    // connected, and a play command against no player is silently dropped.
    val opened = openedAudio?.collectAsStateWithLifecycle()?.value
    var incomingPlaylist by remember { mutableStateOf<com.mero.data.PlaylistLink?>(null) }
    var incomingGroup by remember { mutableStateOf<Pair<String, com.mero.data.GroupPreview>?>(null) }
    var incomingLogin by remember { mutableStateOf<com.mero.data.LoginLink?>(null) }
    var showMeroIdNotice by remember { mutableStateOf(false) }
    // A phone that made its Mero ID by itself (1.16) is told once; one that has none is asked instead (MeroIdOffer).
    LaunchedEffect(Unit) {
        val store = container.meroIdStore
        repeat(30) {
            if (store.noticed) return@LaunchedEffect
            if (store.state == com.mero.data.sync.MeroIdStore.State.ON) {
                showMeroIdNotice = true
                return@LaunchedEffect
            }
            if (store.state == com.mero.data.sync.MeroIdStore.State.OFF) return@LaunchedEffect
            kotlinx.coroutines.delay(2000)
        }
    }
    if (showMeroIdNotice) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { },
            title = { androidx.compose.material3.Text("Your library now follows you") },
            text = {
                androidx.compose.material3.Text(
                    "Mero made you a Mero ID. Your likes, playlists and listening taste are copied, encrypted, so " +
                        "another phone or the Mero app on a computer can have them too. Nothing is lost or replaced, " +
                        "and Mero works the same without it. Turn it off any time in Settings > Mero ID.",
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    container.meroIdStore.noticed = true
                    showMeroIdNotice = false
                }) { androidx.compose.material3.Text("Got it") }
            },
        )
    }
    com.mero.ui.settings.MeroIdOffer()
    incomingLogin?.let { link ->
        com.mero.ui.settings.ApproveLoginDialog(link.code, link.publicKey, onDone = { incomingLogin = null })
    }
    // A friend asking to listen along or to be friends: a floating card over whatever screen is open.
    var cardRoom by remember { mutableStateOf(0.dp) }
    com.mero.ui.friends.FriendPopup(
        overview = friendsOverview,
        news = friends.news,
        wants = { container.settings.wants(it) },
        onRoom = { cardRoom = it },
        quiet = destination?.hasRoute(FriendsRoute::class) == true && !expanded,
        onListen = ::listenAlongWith,
        onOpenFriends = { openFrom(FriendsRoute) },
        onAllowListen = { id -> friendAct { allowListen(it, id) } },
        onDeclineListen = { id -> friendAct { endListen(it, id) } },
        onAcceptFriend = { id -> friendAct { accept(it, id) } },
        onDeclineFriend = { id -> friendAct { remove(it, id) } },
    )
    incomingGroup?.let { (code, group) ->
        val n = group.songIds.size
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { incomingGroup = null },
            title = { androidx.compose.material3.Text(group.name) },
            text = {
                androidx.compose.material3.Text(
                    "A group playlist: " + n + (if (n == 1) " song" else " songs") + ". Join to add and remove songs together.",
                )
            },
            confirmButton = {
                androidx.compose.foundation.layout.Row {
                    androidx.compose.material3.TextButton(onClick = {
                        incomingGroup = null
                        scope.launch {
                            container.groupSync.join(code).fold(
                                onSuccess = { id ->
                                    toast("Joined " + group.name)
                                    navController.navigate(PlaylistRoute(id)) { launchSingleTop = true }
                                },
                                onFailure = { toast("Couldn't reach Mero's share site. Try again.") },
                            )
                        }
                    }) { androidx.compose.material3.Text("Join") }
                    androidx.compose.material3.TextButton(onClick = {
                        incomingGroup = null
                        scope.launch {
                            container.searchRepository.resolveIds(group.songIds).fold(
                                onSuccess = { songs ->
                                    val added = com.mero.data.addSharedPlaylist(
                                        library,
                                        com.mero.data.SharedPlaylist(group.name, null, songs),
                                    )
                                    if (group.hasCover) container.groupSync.downloadCover(added.id, code)
                                    toast("Added \"" + added.name + "\" with " + added.songCount + " songs")
                                },
                                onFailure = { toast("Couldn't reach Mero's share site. Try again.") },
                            )
                        }
                    }) { androidx.compose.material3.Text("Just add a copy") }
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { incomingGroup = null }) {
                    androidx.compose.material3.Text("Not now")
                }
            },
        )
    }
    incomingPlaylist?.let { link ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { incomingPlaylist = null },
            title = { androidx.compose.material3.Text(link.name) },
            text = {
                androidx.compose.material3.Text(
                    "A playlist from a friend: " + link.ids.size + (if (link.ids.size == 1) " song." else " songs."),
                )
            },
            confirmButton = {
                androidx.compose.foundation.layout.Row {
                    androidx.compose.material3.TextButton(onClick = {
                        incomingPlaylist = null
                        say("Opening " + link.name)
                        scope.launch {
                            container.searchRepository.resolveIds(link.ids).fold(
                                onSuccess = { songs ->
                                    val first = songs.firstOrNull()
                                    if (first == null) {
                                        say("Couldn't find those songs")
                                    } else {
                                        playFrom(first, songs, link.name)
                                        expanded = true
                                    }
                                },
                                onFailure = { say("Couldn't open that playlist. Check your connection and try again.") },
                            )
                        }
                    }) { androidx.compose.material3.Text("Play") }
                    androidx.compose.material3.TextButton(onClick = {
                        incomingPlaylist = null
                        scope.launch {
                            container.searchRepository.resolveIds(link.ids).fold(
                                onSuccess = { songs ->
                                    if (songs.isEmpty()) {
                                        say("Couldn't find those songs")
                                    } else {
                                        val added = com.mero.data.addSharedPlaylist(
                                            library,
                                            com.mero.data.SharedPlaylist(link.name, null, songs),
                                        )
                                        // The sender's cover comes along, and from here it is this phone's own copy.
                                        link.coverCode?.let { code ->
                                            com.mero.data.ShareApi.fetchCover(code)
                                                ?.let { com.mero.data.PlaylistCovers.saveBytes(context, added.id, it) }
                                                ?.let { library.setPlaylistCover(added.id, it) }
                                        }
                                        toast("Added \"" + added.name + "\" with " + added.songCount + " songs")
                                    }
                                },
                                onFailure = { say("Couldn't open that playlist. Check your connection and try again.") },
                            )
                        }
                    }) { androidx.compose.material3.Text("Add to my library") }
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { incomingPlaylist = null }) {
                    androidx.compose.material3.Text("Not now")
                }
            },
        )
    }
    LaunchedEffect(opened, connection.controller != null) {
        val uri = opened ?: return@LaunchedEffect
        if (connection.controller == null) return@LaunchedEffect
        // A computer asking to log in to this phone's Mero ID (its QR).
        com.mero.data.ShareLink.parseLogin(uri.toString())?.let { link ->
            incomingLogin = link
            onOpenedHandled()
            return@LaunchedEffect
        }
        // A friend link: asked first (pendingFriendCode shows the question), never sent blindly.
        if (uri.path.orEmpty().startsWith("/f/") || uri.toString().startsWith("mero://f/")) {
            com.mero.data.friends.FriendLink.parse(uri.toString())?.let { pendingFriendCode = it }
            navController.navigate(FriendsRoute) { launchSingleTop = true }
            onOpenedHandled()
            return@LaunchedEffect
        }
        // A group playlist link: join it, or keep a copy.
        com.mero.data.ShareLink.parseGroup(uri.toString())?.let { code ->
            val existing = playlists.firstOrNull { it.groupCode == code }
            if (existing != null) {
                navController.navigate(PlaylistRoute(existing.id)) { launchSingleTop = true }
                toast("You're already in this group")
            } else {
                say("Opening the group playlist…")
                container.groupSync.preview(code).fold(
                    onSuccess = { incomingGroup = code to it },
                    onFailure = {
                        say(
                            if (it is com.mero.data.GroupGone) "That group playlist doesn't exist"
                            else "Couldn't reach Mero's share site. Try again.",
                        )
                    },
                )
            }
            onOpenedHandled()
            return@LaunchedEffect
        }
        // A short playlist link: the songs (and cover) are on Mero's share site for 30 days.
        com.mero.data.ShareLink.parseShortPlaylist(uri.toString())?.let { short ->
            say("Opening the playlist…")
            com.mero.data.ShareApi.fetchPlaylist(short.code).fold(
                onSuccess = { remote ->
                    incomingPlaylist = com.mero.data.PlaylistLink(
                        remote.name,
                        remote.ids,
                        short.code.takeIf { remote.hasCover },
                    )
                },
                onFailure = { say("That playlist link has expired, or you're offline. Ask for it again.") },
            )
            onOpenedHandled()
            return@LaunchedEffect
        }
        // A playlist shared from Mero (an older, long link): ask what to do with it.
        com.mero.data.ShareLink.parsePlaylist(uri.toString())?.let { link ->
            incomingPlaylist = link
            onOpenedHandled()
            return@LaunchedEffect
        }
        // A YouTube or YouTube Music link, often one shared from Mero itself.
        if (uri.scheme == "http" || uri.scheme == "https") {
            val link = com.mero.data.parseYouTubeLink(uri.toString())
            if (link == null) {
                say("Mero can't open that link")
            } else {
                container.searchRepository.resolveLink(link).fold(
                    onSuccess = { songs ->
                        val first = songs.firstOrNull()
                        when {
                            first == null -> say("Nothing playable at that link")
                            // A song: it, then music like it. A playlist: in its own order.
                            link.videoId != null -> { playWithSimilar(first, "Shared link"); expanded = true }
                            else -> { playFrom(first, songs, "Shared playlist"); expanded = true }
                        }
                    },
                    onFailure = { say("Couldn't open that link. Check your connection and try again.") },
                )
            }
            onOpenedHandled()
            return@LaunchedEffect
        }
        // A playlist file sent from another Mero.
        if (uri.lastPathSegment?.endsWith(".mero", ignoreCase = true) == true ||
            context.contentResolver.getType(uri) == "application/x-mero"
        ) {
            val imported = com.mero.data.importPlaylistFile(context, library, uri)
            say(
                if (imported == null) {
                    "That isn't a Mero playlist file"
                } else {
                    "Added \"" + imported.name + "\" with " + imported.songCount + " songs"
                },
            )
            onOpenedHandled()
            return@LaunchedEffect
        }
        val song = com.mero.data.LocalAudio.songFrom(context, uri)
        if (com.mero.data.LocalAudio.isKept(context, uri)) library.saveSongs(listOf(song))
        songsById = songsById + (song.id to song)
        playFrom(song, listOf(song), "From your phone")
        expanded = true
        // Last, not first. Clearing it changes this effect's own key, and
        // Compose cancels a LaunchedEffect whose key changes — so clearing it
        // up front killed the effect before it had read the file, and every
        // "Open with Mero" did nothing at all.
        onOpenedHandled()
    }

    // The update notification: straight to the update's sheet. Cleared last, for the same reason as openedAudio.
    val wantsUpdate = openUpdate?.collectAsStateWithLifecycle()?.value == true
    LaunchedEffect(wantsUpdate) {
        if (!wantsUpdate) return@LaunchedEffect
        expanded = false
        if (updates.state.value.release() == null) updates.check(manual = true)
        updateSheet = updates.state.value.release() != null
        onOpenUpdateHandled()
    }

    // A tapped reminder: play that song, with the rest of the liked songs after
    // it when it is one of them, so one tap starts an evening rather than a
    // single track.
    val reminded = remindedSong?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(reminded, connection.controller != null) {
        val id = reminded ?: return@LaunchedEffect
        if (connection.controller == null) return@LaunchedEffect
        val song = library.song(id)
        if (song != null) {
            val liked = likedSongs
            playFrom(song, if (liked.any { it.id == id }) liked else listOf(song), "Your favourites")
            expanded = true
        }
        onRemindedHandled()
    }

    // On Android 13+ nothing Mero posts — the update notice, reminders — shows
    // without this. It used to be asked on the first liked song, so someone who
    // never liked anything never heard about an update. Now: once, at setup,
    // after the name question has closed (never two dialogs at once), and on
    // the next launch for anyone already past setup.
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}
    LaunchedEffect(nameDialogOpen) {
        if (!nameDialogOpen &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            !container.settings.boolean(SettingsStore.ASKED_NOTIFICATIONS, false)
        ) {
            container.settings.putBoolean(SettingsStore.ASKED_NOTIFICATIONS, true)
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    var reminderFrequency by remember {
        mutableStateOf(com.mero.data.ReminderFrequency.from(container.settings.string(SettingsStore.REMINDERS, "")))
    }

    /** Following a friend: asks their player for it, or says it is theirs to do. True when that settles it. */
    fun askHost(kind: String, positionMs: Long = 0): Boolean {
        if (together?.following != true) return false
        if (controlled) say("Only ${together.person.name} can do that") else scope.launch { friends.want(kind, positionMs = positionMs)?.let(::say) }
        return true
    }

    fun goBack() {
        markInteraction()
        if (askHost("previous")) return
        connection.controller?.let {
            // Below three seconds, "previous" means the previous track; after that it means restart, as in
            // every music player.
            if (it.currentPosition < 3_000 && it.hasPreviousMediaItem()) {
                it.seekToPreviousMediaItem()
            } else {
                position.intValue = 0
                it.seekTo(0)
            }
        }
    }

    fun playNext() {
        markInteraction()
        if (askHost("next")) return
        connection.controller?.seekToNextMediaItem()
    }

    fun togglePlayback() {
        markInteraction()
        // Allowed to control: everyone pauses. Otherwise it is only this phone that does.
        if (together?.following == true && !controlled && shared?.aloneUntil == null) {
            askHost(if (shared?.paused == true) "play" else "pause")
            return
        }
        connection.controller?.let { controller ->
            when {
                controller.isPlaying -> controller.pause()
                controller.playbackState == Player.STATE_IDLE -> {
                    controller.prepare()
                    controller.play()
                }
                controller.playbackState == Player.STATE_ENDED -> {
                    controller.seekTo(controller.currentMediaItemIndex, 0L)
                    controller.play()
                }
                else -> controller.play()
            }
        }
    }

    // Pre-resolve initial track on cold launch so first play is <= 5ms
    LaunchedEffect(Unit) {
        val warmSong = recentlyPlayed.firstOrNull() ?: persistedQueue.firstOrNull()
        if (warmSong != null) {
            withContext(Dispatchers.IO) {
                container.streamRepository.prefetch(warmSong.id)
            }
        }
    }

    // No speculative pre-resolution of the home shelves here, deliberately.
    // Extraction is a yt-dlp subprocess, so guessing at eight tracks costs
    // eight of them to maybe save one wait — and on device it starved the
    // track actually tapped, taking extraction from ~8s to ~42s. The next
    // track in the queue is the one prefetch that reliably pays off.

    // Resolve the next track's URL while the current one plays, so skipping is instant
    val nextId = queue.firstOrNull()?.id
    LaunchedEffect(nextId) {
        if (nextId == null) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            container.streamRepository.prefetch(nextId)
            runCatching {
                com.mero.playback.MediaCache.warm(
                    container.mediaDataSourceFactory(context),
                    nextId,
                )
            }
        }
    }

    // Lyrics are fetched lazily — only when the sheet is actually open.
    LaunchedEffect(current?.id, overlay) {
        val song = current
        if (overlay != "lyrics" || song == null) return@LaunchedEffect
        lyricsLoading = true
        lyrics = container.lyricsRepository.lyricsFor(song)
        lyricsLoading = false
    }

    // The sleep timer lives at app scope so it keeps counting with the player
    // closed. When it fires, pause rather than tearing the session down.
    DisposableEffect(connection.controller) {
        container.sleepTimer.onExpired = { connection.controller?.pause() }
        onDispose { container.sleepTimer.onExpired = {} }
    }
    LaunchedEffect(endedTick) { if (endedTick > 0) container.sleepTimer.trackEnded() }

    // Stop playing to an empty room. Any touch resets the clock; the check runs
    // once a minute rather than on a timer per interaction.
    LaunchedEffect(toggles["autopause"]) {
        if (toggles["autopause"] != true) return@LaunchedEffect
        // Turning the setting back on starts a fresh idle window rather than
        // inheriting time spent while the setting was disabled.
        markInteraction()
        while (true) {
            delay(60_000)
            val idleMs = android.os.SystemClock.elapsedRealtime() - lastInteractionMs
            if (idleMs >= INACTIVITY_PAUSE_MS && connection.controller?.isPlaying == true) {
                connection.controller?.pause()
            }
        }
    }

    // The first track of a session is the one that feels slow, so resolve the
    // most recently played or first queue track before anybody presses anything.
    LaunchedEffect(Unit) {
        val warm = recentlyPlayed.firstOrNull() ?: persistedQueue.firstOrNull() ?: return@LaunchedEffect
        container.streamRepository.prefetch(warm.id)
    }

    // Scaffold measures the bottom bar and pads the NavHost by it, so the
    // mini-player lives in that slot rather than being positioned by hand — the
    // player still sits outside the NavHost, which is the actual constraint.
    // The tab bar and mini player float over the screens; every screen already pads the bottom of
    // its list by contentPadding, so the last row can scroll clear of them.
    val overlayDensity = androidx.compose.ui.platform.LocalDensity.current
    var overlayHeight by remember { mutableStateOf(0.dp) }
    val contentPadding = PaddingValues(bottom = overlayHeight)

    // The Glass look: the playing song's colour behind every screen. Pure black stays black.
    val glassLook = com.mero.ui.components.LocalGlass.current
    val glow by com.mero.ui.components.rememberSongGlow(
        current?.thumbnailUrl,
        on = glassLook && !(darkInEffect && toggles["amoled"] == true),
        dark = darkInEffect,
    )
    // The full player stops at the phone's bars, so the page goes plain behind it rather than leave a coloured strip there.
    val systemBars = WindowInsets.systemBars
    val behindScreens: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
        drawSongGlow(glow.copy(alpha = glow.alpha * (1f - playerSheet.progress)), systemBars.getTop(this).toFloat(), systemBars.getBottom(this).toFloat())
    }

    Box(
        Modifier
            .fillMaxSize()
            .drawBehind(behindScreens)
            // Initial pass and no consumption: this observes touches, it does
            // not take them from whatever is underneath.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        markInteraction()
                    }
                }
            },
    ) {
        // Every song row in every list swipes the same way: right to play
        // next, left to like. Provided once here rather than wired per screen.
        val swipeActions = remember(likedSongs) {
            com.mero.ui.components.SongSwipeActions(
                playNext = { song -> playNext(song) },
                toggleLike = { song ->
                    val wasLiked = likedSongs.any { it.id == song.id }
                    scope.launch { library.toggleLiked(song) }
                    say(if (wasLiked) "Removed from Liked" else "Added to Liked")
                },
                isLiked = { song -> likedSongs.any { it.id == song.id } },
            )
        }
        androidx.compose.runtime.CompositionLocalProvider(
            com.mero.ui.components.LocalSongSwipeActions provides swipeActions,
        ) {

        Scaffold(
            containerColor = if (glassLook) Color.Transparent else MaterialTheme.colorScheme.background,
        ) { _ ->

            Box(Modifier.fillMaxSize()) {
                // The screens, kept as drawn, for the glass bars and pop-ups floating over them to bend.
                val backdrop = com.mero.ui.components.rememberBackdrop()
                val page = MaterialTheme.colorScheme.background
                val offered = updateState.release()?.takeIf { it.versionName != putOff }
                NavHost(
                    navController = navController,
                    startDestination = Home,
                    modifier = Modifier
                        .fillMaxSize()
                        .backdropSource(backdrop) { drawRect(page); behindScreens() }
                        .padding(top = androidx.compose.animation.core.animateDpAsState(
                            maxOf(cardRoom, if (offered != null) com.mero.ui.components.UPDATE_PILL_HEIGHT else 0.dp),
                            label = "update-bar",
                        ).value),
                    // Between tabs, a plain fade: neither is further in than the other. Into a page, it comes from
                    // the right and the one behind gives way a little; Back is the same thing the other way round.
                    enterTransition = { if (betweenTabs()) PageIn else PageIn + slideInHorizontally(PageSlide) { it / 8 } },
                    exitTransition = { if (betweenTabs()) PageOut else PageOut + slideOutHorizontally(PageSlide) { -it / 16 } },
                    popEnterTransition = { if (betweenTabs()) PageIn else PageIn + slideInHorizontally(PageSlide) { -it / 16 } },
                    popExitTransition = { if (betweenTabs()) PageOut else PageOut + slideOutHorizontally(PageSlide) { it / 8 } },
                ) {
                    composable<Home> {
                        // Genre shelves ordered by the artists this listener likes
                        // and plays; mixes from the same history.
                        val affinity = remember(mostPlayed, likedSongs) {
                            HashMap<String, Int>().apply {
                                likedSongs.forEach { merge(com.mero.data.primaryArtist(it), 2, Int::plus) }
                                mostPlayed.forEach { merge(com.mero.data.primaryArtist(it), 1, Int::plus) }
                            }
                        }
                        // Daily Mixes (spec v2) need YouTube radios, so they arrive a moment after the rest of Home.
                        var dailyMixes by remember { mutableStateOf<List<com.mero.data.MixSeed>>(emptyList()) }
                        LaunchedEffect(com.mero.data.today(), likedSongs.size) {
                            dailyMixes = runCatching { container.radioRepository.dailyMixes(library.taste(seedLimit = 15)) }.getOrDefault(emptyList())
                        }
                        val mixes = remember(mostPlayed, likedSongs, dailyMixes) {
                            // Today's artists and seeds (Freshness.kt): different every day, always yours.
                            val byArtist = com.mero.data.mixSeedsForDay(mostPlayed + likedSongs, com.mero.data.today())
                            // "Your Mix" first: made from everything this listener loves, not one artist.
                            listOfNotNull(byArtist.firstOrNull()?.let { com.mero.data.MixSeed(com.mero.data.YOUR_MIX, it.seed) }) + dailyMixes + byArtist
                        }
                        HomeScreen(
                            friendsBadge = friendsOverview?.let { it.listenAsks.size + it.incoming.size } ?: 0,
                            onFriends = { openFrom(FriendsRoute) },
                            friendsListening = friendsOverview?.let { o -> o.friends.filter(o::isLive) } ?: emptyList(),
                            following = following,
                            onListenAlong = ::listenAlongWith,
                            sections = personalSections + com.mero.data.rankShelvesByTaste(homeSections, affinity),
                            mixes = mixes,
                            onMix = { mix ->
                                if (mix.dailySeeds.isNotEmpty()) {
                                    scope.launch {
                                        val songs = container.radioRepository.playDaily(mix.dailySeeds, library.taste(seedLimit = 15), servedSongs()).getOrNull().orEmpty()
                                        rememberServed(songs)
                                        val first = songs.firstOrNull()
                                        if (first == null) say("Couldn't make this mix right now. Check your connection.") else playFrom(first, songs, mix.artist)
                                    }
                                } else if (mix.artist != com.mero.data.YOUR_MIX) {
                                    playWithSimilar(mix.seed, mix.artist + " Mix")
                                } else {
                                    scope.launch {
                                        val songs = container.radioRepository.mixFor(library.taste(seedLimit = 15), servedSongs()).getOrNull().orEmpty()
                                        rememberServed(songs)
                                        val first = songs.firstOrNull()
                                        if (first == null) say("Play and like a few songs first, so Mero learns what you enjoy") else playFrom(first, songs, "Your Mix")
                                    }
                                }
                            },
                            onMood = { mood ->
                                say("Starting a " + mood.label.lowercase() + " mix")
                                scope.launch {
                                    container.searchRepository.search(mood.query).fold(
                                        onSuccess = { found ->
                                            val ranked = com.mero.data.rankForTaste(found, library.taste())
                                                .map { it.copy(origin = com.mero.domain.Origin.MIX) }
                                            ranked.firstOrNull()?.let { playFrom(it, ranked, mood.label) }
                                                ?: say("Couldn't find " + mood.label.lowercase() + " songs right now")
                                        },
                                        onFailure = { say("Couldn't reach YouTube. Check your connection and try again.") },
                                    )
                                }
                            },
                            loading = homeLoading,
                            error = homeError,
                            onRetry = { loadHome() },
                            // Pulling down is a deliberate "what's new": it looks for a new Mero too, and says so if there is one.
                            onPull = {
                                scope.launch {
                                    updates.check(manual = true)
                                    if (updates.state.value.release() != null) putOff = null
                                    updates.fetchInBackground()
                                }
                            },
                            onLoadMore = { loadMoreHome() },
                            loadingMore = homeLoadingMore,
                            onSongClick = { song, context -> playFrom(song, context, "Home") },
                            displayName = displayName,
                            recentlyPlayed = recentlyPlayed,
                            contentPadding = contentPadding,
                            customLogo = customLogo,
                        )
                    }

                    composable<SearchRoute> {
                        // Checked on arrival rather than on a timer, so nothing is
                        // ever cleared out from under someone who is looking at it.
                        LaunchedEffect(Unit) {
                            val idle = System.currentTimeMillis() - lastSearchAt
                            if (query.isNotBlank() && idle > SEARCH_FORGET_MS) query = ""
                        }

                        var results by remember { mutableStateOf<List<SearchItem>>(emptyList()) }
                        var continuationToken by remember { mutableStateOf<String?>(null) }
                        // Songs whose radio has already been added after YouTube's
                        // own pages ran out (see nextRadioSeed).
                        var radioSeeds by remember { mutableStateOf(emptySet<String>()) }
                        var isSearching by remember { mutableStateOf(false) }
                        var isLoadingMore by remember { mutableStateOf(false) }
                        var searchError by remember { mutableStateOf<String?>(null) }
                        var searchAttempt by remember { mutableStateOf(0) }
                        var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }

                        LaunchedEffect(query) {
                            val trimmed = query.trim()
                            if (trimmed.length < 2) {
                                suggestions = emptyList()
                                return@LaunchedEffect
                            }
                            delay(150)
                            container.searchRepository.suggest(trimmed).onSuccess { s ->
                                suggestions = s.queries
                                    .filterNot { it.equals(trimmed, ignoreCase = true) }
                                    .take(6)
                            }
                        }

                        // Active live search as the user writes ("since writing")
                        LaunchedEffect(query, searchTab, searchAttempt) {
                            val trimmed = query.trim()
                            radioSeeds = emptySet()
                            if (trimmed.isBlank()) {
                                results = emptyList()
                                continuationToken = null
                                isSearching = false
                                searchError = null
                                return@LaunchedEffect
                            }
                            // Short enough to feel live from the first letter,
                            // long enough that holding a key down does not fire a
                            // request per character.
                            delay(120)
                            isSearching = true
                            if (searchTab == "Podcasts") {
                                // Apple's directory, not YouTube: one page, no
                                // continuation, and a show rather than a track.
                                container.podcastRepository.search(trimmed).fold(
                                    onSuccess = {
                                        results = it
                                        continuationToken = null
                                        searchError = null
                                    },
                                    onFailure = { e -> searchError = searchFailureText(e) },
                                )
                                isSearching = false
                                return@LaunchedEffect
                            }
                            // A pasted YouTube address plays what it points at, even
                            // when YouTube Music has no song entry for it.
                            val link = com.mero.data.parseYouTubeLink(trimmed)
                            if (link != null) {
                                container.searchRepository.resolveLink(link).fold(
                                    onSuccess = { songs ->
                                        results = songs.map {
                                            SearchItem(
                                                id = it.id,
                                                title = it.title,
                                                subtitle = listOf(it.artist, it.durationSec.takeIf { d -> d > 0 }?.asClock())
                                                    .filterNotNull().filter { t -> t.isNotBlank() }.joinToString(" · "),
                                                thumbnailUrl = it.thumbnailUrl,
                                                type = SearchResultType.Song,
                                                song = it,
                                            )
                                        }
                                        continuationToken = null
                                        searchError = if (songs.isEmpty()) "Nothing playable at that link" else null
                                        songs.firstOrNull()?.let(::warmForPlayback)
                                    },
                                    onFailure = { searchError = "Couldn't open that link. Check it and your connection, then try again." },
                                )
                                isSearching = false
                                return@LaunchedEffect
                            }
                            container.searchRepository.searchItemsPage(
                                trimmed,
                                when (searchTab) {
                                    "Albums" -> SearchResultType.Album
                                    "Artists" -> SearchResultType.Artist
                                    "Playlists" -> SearchResultType.Playlist
                                    else -> SearchResultType.Song
                                },
                            ).fold(
                                onSuccess = { page ->
                                    results = page.items
                                    continuationToken = page.continuation
                                    searchError = null
                                    isSearching = false
                                    page.items.firstOrNull()?.song?.let(::warmForPlayback)
                                },
                                onFailure = { e ->
                                    searchError = searchFailureText(e)
                                    isSearching = false
                                },
                            )
                        }

                        fun loadMoreResults() {
                            val trimmed = query.trim()
                            val tab = searchTab
                            if (trimmed.isBlank() || isLoadingMore || isSearching) return
                            // A page that arrives after the search changed belongs to
                            // the old search; appending it mixed two searches together.
                            fun stillCurrent() = query.trim() == trimmed && searchTab == tab
                            val token = continuationToken
                            if (token == null) {
                                // YouTube's pages are done. Songs keep going with what
                                // is like the results, one result's radio at a time.
                                if (tab != "Songs") return
                                isLoadingMore = true
                                scope.launch {
                                    var tries = 0
                                    while (tries++ < 4 && stillCurrent()) {
                                        val seed = com.mero.ui.search.nextRadioSeed(results, radioSeeds) ?: break
                                        radioSeeds = radioSeeds + seed.id
                                        val more = container.radioRepository.radioFor(seed.id).getOrNull().orEmpty()
                                        if (!stillCurrent()) break
                                        val (merged, added) = com.mero.ui.search.appendSongs(results, more)
                                        results = merged
                                        // A radio of songs already shown adds nothing;
                                        // try the next result rather than stop.
                                        if (added > 0) break
                                    }
                                    isLoadingMore = false
                                }
                                return
                            }
                            isLoadingMore = true
                            scope.launch {
                                container.searchRepository.searchItemsPage(
                                    trimmed,
                                    when (searchTab) {
                                        "Albums" -> SearchResultType.Album
                                        "Artists" -> SearchResultType.Artist
                                        "Playlists" -> SearchResultType.Playlist
                                        else -> SearchResultType.Song
                                    },
                                    continuation = token,
                                ).fold(
                                    onSuccess = { page ->
                                        if (stillCurrent()) {
                                            val existingIds = results.map { it.id }.toSet()
                                            val newItems = page.items.filter { it.id !in existingIds }
                                            results = results + newItems
                                            continuationToken = page.continuation
                                        }
                                        isLoadingMore = false
                                    },
                                    onFailure = {
                                        isLoadingMore = false
                                    },
                                )
                            }
                        }

                        // Speech-to-text from whatever recogniser the phone has; a
                        // song, an artist or a line of lyrics all work, because the
                        // search behind it already matches lyrics.
                        val voiceIntent = remember {
                            Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(
                                    android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                                )
                                .putExtra(
                                    android.speech.RecognizerIntent.EXTRA_PROMPT,
                                    "Say a song, an artist or a line of the lyrics",
                                )
                        }
                        val canListen = remember { voiceIntent.resolveActivity(context.packageManager) != null }
                        val voiceLauncher = rememberLauncherForActivityResult(
                            ActivityResultContracts.StartActivityForResult(),
                        ) { result ->
                            val heard = result.data
                                ?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
                                ?.firstOrNull()
                                ?.trim()
                            if (!heard.isNullOrEmpty()) {
                                query = heard
                                lastSearchAt = System.currentTimeMillis()
                            }
                        }

                        // Genres this listener's artists are on come first; the rest take turns, a new
                        // order each day. Worked out on arrival, so tiles never move under a finger.
                        val genreOrder = remember(likedSongs.isEmpty(), mostPlayed.isEmpty()) {
                            val affinity = HashMap<String, Int>().apply {
                                likedSongs.forEach { merge(com.mero.data.primaryArtist(it), 2, Int::plus) }
                                mostPlayed.forEach { merge(com.mero.data.primaryArtist(it), 1, Int::plus) }
                            }
                            com.mero.data.orderTiles(
                                container.homeRepository.seeds.map { it.titleCase() },
                                tileInfo,
                                affinity,
                                tileDay,
                            )
                        }
                        SearchScreen(
                            genres = genreOrder.map {
                                com.mero.ui.search.GenreCardData(it, tileInfo[it]?.artFor(tileDay))
                            },
                            podcastArt = com.mero.ui.search.PODCAST_CATEGORIES.associateWith {
                                tileInfo[com.mero.ui.search.PODCAST_KEY + it]?.artFor(tileDay)
                            },
                            onNeedArt = needArt,
                            suggestedArtists = suggestedArtists,
                            recentlyPlayed = recentlyPlayed,
                            onSongClick = { song -> playFrom(song, recentlyPlayed, "Search") },
                            onGenreClick = { genre -> query = genre },
                            query = query,
                            onQueryChange = {
                                query = it
                                lastSearchAt = System.currentTimeMillis()
                            },
                            onSearch = {},
                            selectedTab = searchTab,
                            onTabChange = { searchTab = it },
                            results = results,
                            isSearching = isSearching,
                            isLoadingMore = isLoadingMore,
                            hasMoreResults = continuationToken != null ||
                                (searchTab == "Songs" && com.mero.ui.search.nextRadioSeed(results, radioSeeds) != null),
                            onLoadMore = { loadMoreResults() },
                            nowPlayingId = current?.id,
                            onResultClick = { item ->
                                // What was opened is what is worth finding again, shown
                                // as itself next time the search box is tapped.
                                rememberResult(item)
                                when (item.type) {
                                    SearchResultType.Song -> item.song?.let { song ->
                                        playWithSimilar(song, "Search")
                                    }
                                    SearchResultType.Artist ->
                                        navController.navigate(ArtistRoute(item.browseId ?: item.id)) {
                                            launchSingleTop = true
                                        }
                                    // Opened, not played. Half the reason to tap an
                                    // album is that you want a particular track on
                                    // it, and starting at one takes that away.
                                    SearchResultType.Album -> navController.navigate(
                                        CollectionRoute(
                                            browseId = item.browseId ?: item.id,
                                            title = item.title,
                                            subtitle = item.subtitle,
                                            artworkUrl = item.thumbnailUrl,
                                            kind = "album",
                                        ),
                                    ) { launchSingleTop = true }

                                    SearchResultType.Podcast -> navController.navigate(
                                        CollectionRoute(
                                            browseId = item.browseId ?: item.id,
                                            title = item.title,
                                            subtitle = item.subtitle,
                                            artworkUrl = item.thumbnailUrl,
                                            kind = "podcast",
                                        ),
                                    ) { launchSingleTop = true }

                                    SearchResultType.Playlist -> navController.navigate(
                                        CollectionRoute(
                                            browseId = item.browseId ?: item.id,
                                            title = item.title,
                                            subtitle = item.subtitle,
                                            artworkUrl = item.thumbnailUrl,
                                            kind = "playlist",
                                        ),
                                    ) { launchSingleTop = true }
                                }
                            },
                            onSongMore = { menuSong = it },
                            contentPadding = contentPadding,
                            recentResults = recentResults,
                            adding = if (!addingSongs || together == null) null else com.mero.ui.search.Adding(
                                together.person.takeIf { together.following },
                                addedSongs,
                                onAdd = { song ->
                                    addedSongs = addedSongs + song.id
                                    val queued = com.mero.data.friends.Queued.of(song)
                                    if (together.following) {
                                        scope.launch { friends.want("add", queued)?.let { addedSongs = addedSongs - song.id; say(it) } }
                                    } else {
                                        val me = friendsOverview?.me
                                        friends.edits.tryEmit(com.mero.data.friends.Want(0, "add", com.mero.data.friends.Person(me?.id ?: 0, "you", null), song = queued))
                                    }
                                },
                                onDone = { addingSongs = false; expanded = true; togetherOpen = true },
                            ),
                            onClearRecent = {
                                recentResults = emptyList()
                                recentStore.save(emptyList())
                            },
                            suggestions = suggestions,
                            onPodcastCategory = { category ->
                                searchTab = "Podcasts"
                                query = category
                                lastSearchAt = System.currentTimeMillis()
                            },
                            error = searchError,
                            onRetry = { searchAttempt++ },
                            onVoice = if (canListen) {
                                { runCatching { voiceLauncher.launch(voiceIntent) } }
                            } else {
                                null
                            },
                        )
                    }

                    composable<AddSongsRoute> { entry ->
                        val route = entry.toRoute<AddSongsRoute>()
                        val meta by library.playlist(route.playlistId).collectAsStateWithLifecycle(null)
                        val inPlaylist by library.playlistSongs(route.playlistId)
                            .collectAsStateWithLifecycle(emptyList())
                        var addQuery by remember { mutableStateOf("") }
                        var addResults by remember { mutableStateOf(emptyList<Song>()) }
                        var addSearching by remember { mutableStateOf(false) }

                        LaunchedEffect(addQuery) {
                            val q = addQuery.trim()
                            if (q.isEmpty()) {
                                addResults = emptyList()
                                return@LaunchedEffect
                            }
                            delay(200)
                            addSearching = true
                            container.searchRepository.search(q).onSuccess { addResults = it }
                            addSearching = false
                        }

                        AddSongsScreen(
                            playlistName = meta?.name ?: "this playlist",
                            query = addQuery,
                            onQueryChange = { addQuery = it },
                            results = addResults,
                            suggestions = recentlyPlayed.take(30),
                            searching = addSearching,
                            alreadyIn = inPlaylist.mapTo(HashSet()) { it.id },
                            onAdd = { song ->
                                songsById = songsById + (song.id to song)
                                addSongTo(route.playlistId, song)
                            },
                            onAddFromPhone = { pickFromPhone(route.playlistId) },
                            onBack = { navController.popBackStack() },
                            contentPadding = contentPadding,
                        )
                    }

                    composable<CollectionRoute> { entry ->
                        val route = entry.toRoute<CollectionRoute>()
                        var tracks by remember(route.browseId) { mutableStateOf(emptyList<Song>()) }
                        var tracksLoading by remember(route.browseId) { mutableStateOf(true) }
                        var tracksError by remember(route.browseId) { mutableStateOf<String?>(null) }

                        /** Episode dates, for the row subtitle. Empty for albums and playlists. */
                        var published by remember(route.browseId) { mutableStateOf(emptyMap<String, Long>()) }

                        suspend fun fetch() {
                            tracksLoading = true
                            val repo = container.artistRepository
                            val result = when (route.kind) {
                                "playlist" -> repo.playlistSongs(route.browseId)
                                "podcast" -> container.podcastRepository.episodes(route.browseId).map { eps ->
                                    published = eps.mapNotNull { e -> e.publishedAt?.let { e.song.id to it } }.toMap()
                                    eps.map { it.song }
                                }
                                else -> repo.albumSongs(route.browseId)
                            }
                            result.fold(
                                onSuccess = {
                                    tracks = it
                                    tracksError = null
                                    songsById = songsById + it.associateBy { song -> song.id }
                                },
                                onFailure = { tracksError = it.message ?: it.toString() },
                            )
                            tracksLoading = false
                        }
                        LaunchedEffect(route.browseId) { fetch() }

                        CollectionScreen(
                            title = route.title,
                            subtitle = listOfNotNull(
                                route.subtitle.takeIf { it.isNotBlank() },
                                tracks.size.takeIf { it > 0 }?.let {
                                    val noun = if (route.kind == "podcast") "episode" else "song"
                                    "$it $noun" + if (it == 1) "" else "s"
                                },
                            ).joinToString(" · "),
                            // The tracks carry the album's own art, so prefer it:
                            // a cover URL squeezed through a navigation argument
                            // has to survive being encoded into a route path, and
                            // an empty square is the visible cost when it does not.
                            artworkUrl = tracks.firstOrNull()?.thumbnailUrl ?: route.artworkUrl,
                            songs = tracks,
                            loading = tracksLoading,
                            error = tracksError,
                            nowPlayingId = current?.id,
                            onPlayFrom = { song -> playFrom(song, tracks, route.title) },
                            onPlayAll = {
                                tracks.firstOrNull()?.let { playFrom(it, tracks, route.title) }
                            },
                            onShuffle = {
                                val shuffled = tracks.shuffled()
                                shuffled.firstOrNull()?.let { playFrom(it, shuffled, route.title) }
                            },
                            onSongMore = { menuSong = it },
                            numbered = route.kind != "podcast",
                            rowSubtitle = if (route.kind == "podcast") {
                                { song -> episodeLine(published[song.id], song.durationSec) }
                            } else {
                                { song -> song.artist }
                            },
                            onRetry = { scope.launch { fetch() } },
                            onBack = { navController.popBackStack() },
                            contentPadding = contentPadding,
                            onSave = if (route.kind == "podcast" || tracks.isEmpty()) null else {
                                {
                                    scope.launch {
                                        val id = library.createPlaylist(route.title)
                                        library.addToPlaylist(id, tracks)
                                        toast("Saved ${route.title} to your library")
                                    }
                                }
                            },
                            onAddAll = if (route.kind == "podcast" || tracks.isEmpty()) null else {
                                { addingAll = route.title to tracks }
                            },
                        )
                    }

                    composable<ArtistRoute> { entry ->
                        val route = entry.toRoute<ArtistRoute>()
                        var artistData by remember(route.artistId) { mutableStateOf<com.mero.domain.ArtistPageData?>(null) }
                        var artistLoading by remember(route.artistId) { mutableStateOf(true) }
                        var artistError by remember(route.artistId) { mutableStateOf<String?>(null) }
                        LaunchedEffect(route.artistId) {
                            artistLoading = true
                            container.artistRepository.artist(route.artistId).fold(
                                onSuccess = { artistData = it; artistError = null },
                                onFailure = { artistError = it.message ?: it.toString() },
                            )
                            artistLoading = false
                        }
                        ArtistScreen(
                            data = artistData,
                            loading = artistLoading,
                            error = artistError,
                            onBack = { navController.popBackStack() },
                            // Same rule as search: opened, not played.
                            onPlaylistClick = { playlist ->
                                navController.navigate(
                                    CollectionRoute(
                                        browseId = playlist.browseId,
                                        title = playlist.title,
                                        subtitle = artistData?.name.orEmpty(),
                                        artworkUrl = playlist.thumbnailUrl,
                                        kind = "playlist",
                                    ),
                                ) { launchSingleTop = true }
                            },
                            onAlbumClick = { album ->
                                navController.navigate(
                                    CollectionRoute(
                                        browseId = album.browseId,
                                        title = album.title,
                                        subtitle = listOfNotNull(
                                            artistData?.name?.takeIf { it.isNotBlank() },
                                            album.year?.toString(),
                                        ).joinToString(" · "),
                                        artworkUrl = album.thumbnailUrl,
                                        kind = "album",
                                    ),
                                ) { launchSingleTop = true }
                            },
                            onSongClick = { song -> playFrom(song, artistData?.songs.orEmpty(), "Artist") },
                            onSongMore = { menuSong = it },
                            contentPadding = contentPadding,
                        )
                    }

                    composable<Library> {
                        LibraryScreen(
                            selectedTab = libraryTab,
                            onTabChange = { libraryTab = it },
                            liked = likedShown,
                            recentlyPlayed = recentlyPlayed,
                            mostPlayed = mostPlayed,
                            downloads = downloadsShown,
                            orderOf = { tab ->
                                when (tab) {
                                    "Liked" -> likedOrder
                                    "Downloads" -> downloadOrder
                                    else -> null
                                }
                            },
                            onOrder = { tab, order ->
                                if (tab == "Liked") likedOrder = order else downloadOrder = order
                                container.settings.putString("sort_" + tab.lowercase(), order.name)
                            },
                            onDevice = onDeviceSongs,
                            onAddFromPhone = { pickFromPhone(null) },
                            onImport = { navController.navigate(ImportRoute) },
                            playlists = playlists,
                            smartPlaylists = smartPlaylists,
                            onOpenPlaylist = { navController.navigate(PlaylistRoute(it)) },
                            onOpenSmartPlaylist = { navController.navigate(SmartPlaylistRoute(it)) },
                            onCreatePlaylist = { name ->
                                scope.launch {
                                    library.createPlaylist(name)
                                    toast("Created ${name.trim()}")
                                }
                            },
                            onCreateSmartPlaylist = { name, rule, minPlays, artist ->
                                scope.launch { library.createSmartPlaylist(name, rule, minPlays, artist) }
                            },
                            onSongMore = { menuSong = it },
                            nowPlayingId = current?.id,
                            onSongClick = { song -> playFrom(song, librarySongs, libraryTab) },
                            onSettingsClick = { openFrom(SettingsRoute) },
                            onBrowse = { openFrom(SearchRoute) },
                            onPlayAll = { songs, shuffled ->
                                val order = if (shuffled) songs.shuffled() else songs
                                order.firstOrNull()?.let { playFrom(it, order, libraryTab) }
                            },
                            contentPadding = contentPadding,
                        )
                    }

                    composable<Equalizer> {
                        // The analyser only runs its FFT while this screen is up.
                        val spectrum = audioEffects.spectrum
                        DisposableEffect(Unit) {
                            spectrum.listening = true
                            onDispose { spectrum.listening = false }
                        }
                        val levels by spectrum.bands.collectAsStateWithLifecycle()
                        // Bass band drives the haptics; the analyser is already
                        // producing it, so this costs nothing extra.
                        LaunchedEffect(levels) {
                            container.beatHaptics.onLowBandLevel(
                                levels.getOrElse(1) { 0f },
                                android.os.SystemClock.elapsedRealtime(),
                            )
                        }
                        EqualizerScreen(
                            spectrumLevels = levels,
                            outputRoute = outputRoute,
                            detectedRoute = container.outputRoute.detected,
                            routeOverride = routeOverride,
                            onRouteOverrideChange = { picked ->
                                routeOverride = picked
                                container.settings.putString(
                                    SettingsStore.ROUTE_OVERRIDE,
                                    picked?.name.orEmpty(),
                                )
                            },
                            crossfeed = crossfeed,
                            onCrossfeedChange = {
                                crossfeed = it
                                audioEffects.setCrossfeed(it)
                                container.settings.putFloat("crossfeed", it)
                            },
                            speed = playbackSpeed,
                            onSpeedChange = {
                                playbackSpeed = it
                                connection.controller?.setPlaybackSpeed(it)
                                container.settings.putFloat(SettingsStore.PLAYBACK_SPEED, it)
                            },
                            hapticIntensity = hapticIntensity,
                            onHapticIntensityChange = {
                                hapticIntensity = it
                                container.beatHaptics.setIntensity(it)
                                container.settings.putFloat("haptics", it)
                            },
                            enabled = eqEnabled,
                            onEnabledChange = {
                                eqEnabled = it
                                audioEffects.setEnabled(it)
                                container.settings.putBoolean(SettingsStore.EQ_ENABLED, it)
                            },
                            onPresetChange = { name ->
                                preset = name
                                bands = EqPresets.bands(name)
                                audioEffects.setBands(bands)
                                autoLevel()
                                saveEq()
                            },
                            bands = bands,
                            selectedBand = selectedBand,
                            onSelectBand = { selectedBand = it },
                            onBandChange = { index, band ->
                                bands = bands.toMutableList().also { it[index] = band }
                                preset = "Custom"
                                audioEffects.setBand(index, band)
                                autoLevel()
                                saveEq()
                            },
                            preamp = preamp,
                            onPreampChange = { preamp = it; audioEffects.setPreamp(it); saveEq() },
                            toggles = toggles,
                            onToggle = { key, value ->
                                onToggle(key, value)
                                when (key) {
                                    "norm" -> audioEffects.setNormalization(value)
                                    "silence" -> audioEffects.skipSilence.value = value
                                    "eqmatch" -> if (value) { autoLevel(); saveEq() }
                                }
                            },
                            onImport = { eqImporter.launch("*/*") },
                            onBack = { leaveEqualizer() },
                            contentPadding = contentPadding,
                        )
                        // The system back gesture never reaches the screen's own
                        // back arrow, and without this it popped to whatever browse
                        // screen was underneath — so opening the equalizer from a
                        // playing track and pressing back landed on Home.
                        BackHandler(enabled = cameFromPlayer) { leaveEqualizer() }
                    }

                    composable<PlaylistRoute> { entry ->
                        val route: PlaylistRoute = entry.toRoute()
                        val meta by library.playlist(route.playlistId)
                            .collectAsStateWithLifecycle(null)
                        val stored by library.playlistSongs(route.playlistId)
                            .collectAsStateWithLifecycle(emptyList())
                        val orderKey = "sort_" + route.playlistId
                        var order by remember(orderKey) {
                            mutableStateOf(SongOrder.of(container.settings.string(orderKey, ""), SongOrder.OldestFirst))
                        }
                        val songs = remember(stored, order, playCounts) { stored.inOrder(order, SongOrder.OldestFirst, playCounts) }
                        val notSynced by container.groupSync.failed.collectAsStateWithLifecycle()
                        var quiet by remember(orderKey) { mutableStateOf(route.playlistId in com.mero.data.QuietPlaylists.all(container.settings)) }
                        val groupCode = meta?.groupCode
                        // Opening a group playlist brings it up to date.
                        LaunchedEffect(groupCode) { if (groupCode != null) container.groupSync.sync(route.playlistId) }

                        PlaylistDetailScreen(
                            name = meta?.name ?: "Playlist",
                            description = meta?.description,
                            coverUri = meta?.coverUri,
                            songs = songs,
                            quiet = quiet,
                            onQuiet = {
                                quiet = it
                                com.mero.data.QuietPlaylists.set(container.settings, route.playlistId, it)
                                say(if (it) "Songs here no longer shape your suggestions" else "Songs here shape your suggestions again")
                            },
                            firstCover = stored.firstOrNull()?.thumbnailUrl,
                            order = order,
                            onOrder = {
                                order = it
                                container.settings.putString(orderKey, it.name)
                            },
                            nowPlayingId = current?.id,
                            onBack = { navController.popBackStack() },
                            onPlay = { song -> playFrom(song, songs, meta?.name ?: "Playlist") },
                            onPlayAll = {
                                songs.firstOrNull()?.let {
                                    playFrom(it, songs, meta?.name ?: "Playlist")
                                }
                            },
                            onShuffle = {
                                val shuffledQueue = songs.shuffled()
                                shuffledQueue.firstOrNull()?.let {
                                    shuffle = true
                                    playFrom(it, shuffledQueue, meta?.name ?: "Playlist")
                                }
                            },
                            onSongMore = { menuFrom = route.playlistId; menuSong = it },
                            onRename = { name ->
                                scope.launch { library.renamePlaylist(route.playlistId, name) }
                            },
                            onDescriptionChange = { text ->
                                scope.launch { library.setPlaylistDescription(route.playlistId, text) }
                            },
                            onPickCover = { coverTarget = route.playlistId; coverPicker.launch("image/*") },
                            onAddSongs = {
                                navController.navigate(AddSongsRoute(route.playlistId)) { launchSingleTop = true }
                            },
                            onClearCover = {
                                scope.launch {
                                    library.setPlaylistCover(route.playlistId, null)
                                    withContext(Dispatchers.IO) { com.mero.data.PlaylistCovers.delete(context, route.playlistId) }
                                }
                            },
                            onDelete = {
                                scope.launch {
                                    library.deletePlaylist(route.playlistId)
                                    withContext(Dispatchers.IO) { com.mero.data.PlaylistCovers.delete(context, route.playlistId) }
                                }
                                toast("Playlist deleted")
                                navController.popBackStack()
                            },
                            onShare = {
                                scope.launch {
                                    val sent = com.mero.ui.components.sharePlaylist(
                                        context,
                                        meta?.name ?: "Playlist",
                                        stored,
                                        meta?.coverUri,
                                    )
                                    if (sent == null) {
                                        toast("There are no songs here to share")
                                    } else if (!sent.short) {
                                        toast("Offline: sent the long link, without the cover")
                                    } else if (sent.shared < sent.total) {
                                        toast("Shared the first ${sent.shared} songs: a link can't hold more")
                                    }
                                }
                            },
                            isGroup = groupCode != null,
                            notSynced = route.playlistId in notSynced,
                            onRetrySync = { scope.launch { container.groupSync.sync(route.playlistId) } },
                            onMakeGroup = {
                                scope.launch {
                                    container.groupSync.makeGroup(route.playlistId).fold(
                                        onSuccess = { link ->
                                            toast("Made a group playlist")
                                            com.mero.ui.components.shareGroup(context, meta?.name ?: "Playlist", songs, meta?.coverUri, link)
                                        },
                                        onFailure = {
                                            toast(
                                                if (it is IllegalArgumentException) it.message ?: "Add a song first"
                                                else "Couldn't reach Mero's share site. Try again.",
                                            )
                                        },
                                    )
                                }
                            },
                            onInvite = {
                                groupCode?.let { code ->
                                    scope.launch {
                                        com.mero.ui.components.shareGroup(
                                            context,
                                            meta?.name ?: "Playlist",
                                            songs,
                                            meta?.coverUri,
                                            com.mero.data.ShareLink.shortGroup(code),
                                        )
                                    }
                                }
                            },
                            onLeave = {
                                scope.launch {
                                    container.groupSync.leave(route.playlistId)
                                    toast("Left the group")
                                }
                            },
                            contentPadding = contentPadding,
                        )
                    }

                    composable<SmartPlaylistRoute> { entry ->
                        val route: SmartPlaylistRoute = entry.toRoute()
                        val summary = smartPlaylists.firstOrNull { it.id == route.playlistId }
                        val stored by if (summary == null) {
                            kotlinx.coroutines.flow.flowOf(emptyList())
                        } else {
                            library.smartPlaylistSongs(summary)
                        }.collectAsStateWithLifecycle(emptyList())
                        val orderKey = "sort_" + route.playlistId
                        var order by remember(orderKey) {
                            mutableStateOf(SongOrder.of(container.settings.string(orderKey, ""), SongOrder.Rule))
                        }
                        val songs = remember(stored, order, playCounts) { stored.inOrder(order, SongOrder.Rule, playCounts) }

                        PlaylistDetailScreen(
                            name = summary?.name ?: "Smart playlist",
                            // A smart playlist is defined by its rule, so there is
                            // nothing here for a person to name or illustrate.
                            description = null,
                            coverUri = null,
                            songs = songs,
                            firstCover = stored.firstOrNull()?.thumbnailUrl,
                            order = order,
                            orders = SongOrder.smart,
                            onOrder = {
                                order = it
                                container.settings.putString(orderKey, it.name)
                            },
                            nowPlayingId = current?.id,
                            onBack = { navController.popBackStack() },
                            onPlay = { song -> playFrom(song, songs, summary?.name ?: "Smart playlist") },
                            onPlayAll = { songs.firstOrNull()?.let { playFrom(it, songs, summary?.name ?: "Smart playlist") } },
                            onShuffle = {
                                val shuffled = songs.shuffled()
                                shuffled.firstOrNull()?.let { playFrom(it, shuffled, summary?.name ?: "Smart playlist") }
                            },
                            onSongMore = { menuSong = it },
                            onRename = {},
                            onDescriptionChange = {},
                            onPickCover = {},
                            onClearCover = {},
                            onAddSongs = null,
                            onDelete = {
                                scope.launch { library.deleteSmartPlaylist(route.playlistId) }
                                navController.popBackStack()
                            },
                            contentPadding = contentPadding,
                        )
                    }

                    composable<ImportRoute> {
                        ImportScreen(
                            url = importUrl,
                            onUrlChange = { importUrl = it; if (importState is ImportState.Failed) importState = ImportState.Idle },
                            state = importState,
                            onImport = {
                                val link = importUrl
                                importState = ImportState.Working("Reading the playlist...")
                                scope.launch {
                                    val result = if (importSourceOf(link) == ImportSource.SPOTIFY) {
                                        container.importRepository.importSpotify(link) { done, total ->
                                            importState = ImportState.Working("Finding songs on YouTube Music, $done of $total", done, total)
                                        }
                                    } else {
                                        container.importRepository.importYouTube(link)
                                    }
                                    importState = result.fold(
                                        onSuccess = { imported ->
                                            val id = library.createPlaylist(imported.name)
                                            library.addToPlaylist(id, imported.songs)
                                            ImportState.Done(id, imported.name, imported.songs.size, imported.capped, imported.unmatched)
                                        },
                                        onFailure = { ImportState.Failed(it.message ?: "Couldn't import that playlist. Try again.") },
                                    )
                                }
                            },
                            onOpen = { id ->
                                navController.navigate(PlaylistRoute(id)) { popUpTo<ImportRoute> { inclusive = true } }
                                importUrl = ""
                                importState = ImportState.Idle
                            },
                            onAnother = { importUrl = ""; importState = ImportState.Idle },
                            onBack = { navController.popBackStack() },
                            contentPadding = contentPadding,
                        )
                    }

                    composable<FriendsRoute> {
                        pendingFriendCode?.let { code ->
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { pendingFriendCode = null },
                                title = { Text("Add a friend?") },
                                text = { Text("Send a friend request with this link? They'll see it in Friends and can accept.") },
                                confirmButton = {
                                    androidx.compose.material3.TextButton(onClick = {
                                        pendingFriendCode = null
                                        friendAct { ask(it, com.mero.data.friends.FriendLink.forCode(code)) }
                                    }) { Text("Send request") }
                                },
                                dismissButton = { androidx.compose.material3.TextButton(onClick = { pendingFriendCode = null }) { Text("Not now") } },
                            )
                        }
                        LaunchedEffect(Unit) { friends.refresh() }
                        com.mero.ui.friends.FriendsScreen(
                            overview = friendsOverview,
                            signedIn = friends.signedIn,
                            actions = com.mero.ui.friends.FriendsActions(
                                onBack = { navController.popBackStack() },
                                onTurnOnMeroId = {
                                    scope.launch {
                                        // Said out loud: a button that does nothing reads as broken.
                                        container.meroId.turnOn().exceptionOrNull()?.let { say(com.mero.ui.settings.meroIdProblem(it)) }
                                        friends.refresh()
                                    }
                                },
                                onAsk = { who -> friends.act { ask(it, who) } },
                                onAccept = { id -> friendAct { accept(it, id) } },
                                onRemove = { id -> friendAct { remove(it, id) } },
                                onListenAlong = ::listenAlongWith,
                                onAllowListen = { id -> friendAct { allowListen(it, id) } },
                                onEndListen = ::stopListening,
                                onPlaySong = { f ->
                                    f.presence?.let { p ->
                                        val song = Song(id = p.video, title = p.title, artist = p.artist, durationSec = (p.durationMs / 1000).toInt(), thumbnailUrl = p.thumb)
                                        playWithSimilar(song, f.name + "'s song")
                                    }
                                },
                                onShareLink = ::shareFriendLink,
                                onSetName = { name -> friendAct { setMe(it, name = name) } },
                                onSetShare = { on -> friendAct { setMe(it, share = on) } },
                                onSetOpen = { on -> friendAct { setMe(it, open = on) } },
                            ),
                            contentPadding = contentPadding,
                        )
                    }

                    composable<SettingsRoute> {
                        SettingsScreen(
                            accent = accent,
                            onAccentChange = onAccentChange,
                            themeMode = themeMode,
                            onThemeModeChange = onThemeModeChange,
                            darkInEffect = darkInEffect,
                            displayName = displayName,
                            onEditName = onEditName,
                            downloadFolderLabel = downloadFolderLabel(downloadFolderUri),
                            downloadFolderError = folderError,
                            toggles = toggles,
                            onToggle = onToggle,
                            onEqualizerClick = {
                                // Reached from Settings, so back belongs to Settings.
                                // Clearing the flag matters because leaving the
                                // equalizer any other way than back leaves it set.
                                cameFromPlayer = false
                                navController.navigate(Equalizer)
                            },
                            onImportClick = { navController.navigate(ImportRoute) },
                            onSleepTimerClick = { overlay = "sleep" },
                            sleepSummary = when {
                                sleepRemaining != null -> "Active"
                                sleepAfterTrack -> "Stops at end of track"
                                else -> "Off"
                            },
                            onClearCache = {
                                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                    // Through the owning caches, not the filesystem:
                                    // both keep an index that a directory delete
                                    // leaves pointing at files that no longer exist.
                                    coil3.SingletonImageLoader.get(context).diskCache?.clear()
                                    com.mero.playback.MediaCache.clearStreaming()
                                }
                            },
                            onClearDownloads = {
                                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                    container.libraryRepository.clearDownloadedMarkers()
                                    com.mero.playback.MediaCache.clearExportedDownloads(
                                        context,
                                        downloadFolderUris,
                                    )
                                    com.mero.playback.MediaCache.clearDownloads()
                                }
                            },
                            onChooseDownloadFolder = { folderPicker.launch(MUSIC_FOLDER_URI) },
                            downloadFolderSelected = downloadFolderUri != null,
                            streamCodec = streamCodec,
                            onStreamCodecChange = {
                                streamCodec = it
                                qualityPrefs.edit().putString("stream", it.name).apply()
                                container.streamRepository.setCodecPreference(it)
                            },
                            downloadCodec = downloadCodec,
                            onDownloadCodecChange = {
                                downloadCodec = it
                                qualityPrefs.edit().putString("download", it.name).apply()
                            },
                            batteryUnrestricted = batteryUnrestricted,
                            reminderFrequency = reminderFrequency,
                            onReminderFrequencyChange = {
                                reminderFrequency = it
                                container.settings.putString(SettingsStore.REMINDERS, it.name)
                                if (it != com.mero.data.ReminderFrequency.Off &&
                                    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
                                ) {
                                    notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onBatterySettingsClick = { requestBatteryExemption() },
                            playerVariant = playerVariant,
                            onPlayerVariantChange = {
                                playerVariant = it
                                container.settings.putString(SettingsStore.PLAYER_VARIANT, it.name)
                            },
                            onBack = { navController.popBackStack() },
                            contentPadding = contentPadding,
                            appVersion = updates.installedVersion,
                            updateState = updateState,
                            onSourceClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, android.net.Uri.parse(MERO_SOURCE_URL))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                            onUpdates = {
                                scope.launch {
                                    if (updates.state.value.release() == null) updates.check(manual = true)
                                    updateSheet = updates.state.value.release() != null
                                }
                            },
                        )
                    }
                }
                // After the screens: in the Glass look they paint their colours up to the top edge, over anything before them.
                androidx.compose.animation.AnimatedVisibility(
                    offered != null,
                    Modifier.align(Alignment.TopCenter),
                    enter = androidx.compose.animation.expandVertically(),
                    exit = androidx.compose.animation.shrinkVertically(),
                ) {
                    com.mero.ui.components.UpdatePill(updateState, onOpen = { updateSheet = true }, onDownload = ::downloadUpdate, onInstall = ::installUpdate)
                }

            // Floats over the content: nothing is painted behind the bar except a fade from the
            // content into the page colour (BottomScrim), the way Bhagavatam does it.
            val scrimHeight by androidx.compose.animation.core.animateDpAsState(
                if (current != null) 200.dp else 130.dp,
                androidx.compose.animation.core.tween(200),
                label = "scrim",
            )
            BottomScrim(Modifier.align(Alignment.BottomCenter), height = scrimHeight)
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { overlayHeight = with(overlayDensity) { it.height.toDp() } },
            ) {

                    val song = current
                    androidx.compose.animation.AnimatedVisibility(
                        // It stays put under the full player, which slides over it and uncovers it again.
                        visible = song != null,
                        enter = fadeIn() + androidx.compose.animation.expandVertically(expandFrom = Alignment.Bottom),
                        exit = fadeOut() + androidx.compose.animation.shrinkVertically(shrinkTowards = Alignment.Bottom),
                    ) {
                    if (song != null) {
                        MiniPlayer(
                            song = song,
                            sheet = playerSheet,
                            playing = playing,
                            buffering = buffering,
                            progress = {
                                val d = effectiveDuration(playerDuration.intValue, song)
                                if (d == 0) 0f else (position.intValue.toFloat() / d).coerceIn(0f, 1f)
                            },
                            onExpand = { expanded = true },
                            onPlayPause = { togglePlayback() },
                            onPrevious = ::goBack,
                            onNext = { playNext() },
                            onQueue = { if (together?.following == true) togetherOpen = true else overlay = "queue" },
                            covered = expanded,
                            together = together,
                            behind = backdrop,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    }
                    val tabs = listOf(
                        NavItem("Home", Icons.Rounded.Home, Icons.Outlined.Home, Home, Home::class),
                        NavItem("Search", Icons.Rounded.Search, Icons.Rounded.Search, SearchRoute, SearchRoute::class),
                        NavItem("Library", Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic, Library, Library::class),
                        NavItem("Settings", Icons.Rounded.Settings, Icons.Outlined.Settings, SettingsRoute, SettingsRoute::class),
                    )
                    com.mero.ui.components.GlassTabBar(
                        tabs = tabs.map { com.mero.ui.components.Tab(it.label, it.selectedIcon, it.icon) },
                        on = tabs.indexOfFirst { item -> destination?.hierarchy?.any { it.hasRoute(item.routeClass) } == true },
                        behind = backdrop,
                        onPick = { index ->
                            val item = tabs[index]
                            // Sliding off a tab and back again must not rebuild it.
                            if (destination?.hierarchy?.any { it.hasRoute(item.routeClass) } == true) return@GlassTabBar
                            navController.navigate(item.route) {
                                popUpTo(Home) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    )
            }
            }
        }

        /* ---- Expanded player and its sheets. Outside the NavHost by design. ---- */

        // The player is not a destination (architecture.md Part 1), so back has
        // to close it here rather than in the NavHost.
        //
        // Registered by hand rather than with BackHandler, and only while
        // something is actually open. The dispatcher consults callbacks newest
        // first, and the NavHost registers its own after the composition it
        // sits in has run — so a BackHandler declared anywhere in this file
        // lost to it, whatever the source order. Back then popped the browse
        // screen *underneath* the open player: the press looked like it did
        // nothing, and the second press closed the player onto a screen that
        // had already changed. That is the "back twice" behaviour, and it only
        // showed up when the back stack had something to pop, which is why it
        // happened on some screens and not others.
        //
        // Adding the callback at the moment the player opens puts it after
        // whatever else has registered, which is the only ordering that holds.
        // Closing the menu plays its way out first; the sheet clears `menuSong` once it is gone.
        val menuShown = remember(menuSong) {
            androidx.compose.animation.core.MutableTransitionState(false).apply { targetState = menuSong != null }
        }
        // Read through this: the callback below outlives the menu it was registered before.
        val menuNow by androidx.compose.runtime.rememberUpdatedState(menuShown)
        val playerOwnsBack = menuSong != null || addingToPlaylist != null ||
            overlay != null || expanded
        val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
        DisposableEffect(playerOwnsBack, backDispatcher) {
            if (!playerOwnsBack || backDispatcher == null) {
                return@DisposableEffect onDispose {}
            }
            val callback = object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    when {
                        menuSong != null -> menuNow.targetState = false
                        addingToPlaylist != null -> addingToPlaylist = null
                        overlay != null -> overlay = null
                        else -> expanded = false
                    }
                }
            }
            backDispatcher.addCallback(callback)
            onDispose { callback.remove() }
        }

        // What friends just did, at the foot of whatever is open.
        var friendNote by remember { mutableStateOf<com.mero.data.friends.FriendNews?>(null) }
        LaunchedEffect(Unit) {
            friends.news.collect { n -> if (n !is com.mero.data.friends.FriendNews.Asks && n !is com.mero.data.friends.FriendNews.Started && container.settings.wants(n)) friendNote = n }
        }
        LaunchedEffect(friendNote) { if (friendNote != null) { kotlinx.coroutines.delay(6_000); friendNote = null } }

        val song = current
        if (song != null) {
            com.mero.ui.player.PlayerSheetHost(
                playerSheet,
                // Not the queue-forward one: its list scrolls vertically, and a swipe meant for the list would
                // close the player instead.
                pullable = playerVariant != PlayerVariant.QueueForward,
                // What each layout is painted on, for the strip behind the "listening together" pill.
                color = if (playerVariant == PlayerVariant.Standard) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surfaceContainer,
            ) {
                    CompositionLocalProvider(com.mero.ui.player.LocalSpectrum provides audioEffects.spectrum) {
                    NowPlayingScreen(
                        variant = playerVariant,
                        ui = PlayerUi(
                            song = song,
                            source = together?.takeIf { it.following }?.let { it.person.name + "'s music" } ?: playSource,
                            together = together,
                            pill = if (lost && together?.following == true) "Finding ${together.person.name} again" else together?.line.orEmpty(),
                            note = together?.let { playerNote(it, friendsOverview, shared, hostNext, lost, friends.liked) { stopListening(it.person.id) } },
                            canSkip = !controlled,
                            dim = shared?.aloneUntil != null,
                            playing = playing,
                            liked = liked,
                            shuffle = shuffle,
                            repeat = repeat,
                            upNext = queue,
                            // Only for the track that was actually resolved: a podcast,
                            // a phone file or a cached song showed the previous
                            // YouTube track's "Opus · 164 kbps".
                            qualityLabel = resolved?.takeIf { it.videoId == song.id }?.label,
                            buffering = buffering,
                            durationSec = playerDuration.intValue,
                            output = outputDevice,
                        ),
                        position = positionOf,
                        actions = PlayerActions(
                            onCollapse = { expanded = false },
                            onArtist = { name ->
                                expanded = false
                                query = name
                                searchTab = "Songs"
                                openFrom(SearchRoute)
                            },
                            onPlayPause = { togglePlayback() },
                            onPrev = ::goBack,
                            onNext = { playNext() },
                            onSeek = {
                                // Must be the same duration the bar was drawn
                                // with. It used to seek against the metadata
                                // duration while displaying the player's, so
                                // whenever the two disagreed — which is often,
                                // search metadata is approximate — every seek
                                // landed somewhere other than where it was
                                // dropped.
                                val newPosSec =
                                    (it * effectiveDuration(playerDuration.intValue, song)).toInt()
                                if (askHost("seek", newPosSec * 1000L)) return@PlayerActions
                                position.intValue = newPosSec
                                connection.controller?.seekTo(newPosSec * 1000L)
                            },
                            onLike = {
                                current?.let { song ->
                                    scope.launch { liked = library.toggleLiked(song) }
                                }
                            },
                            onShuffle = {
                                connection.controller?.let {
                                    it.shuffleModeEnabled = !it.shuffleModeEnabled
                                }
                            },
                            onRepeat = {
                                connection.controller?.let {
                                    it.repeatMode = when (it.repeatMode) {
                                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                        else -> Player.REPEAT_MODE_OFF
                                    }
                                }
                            },
                            onQueue = { if (together?.following == true) togetherOpen = true else overlay = "queue" },
                            onTogether = { togetherOpen = true },
                            onLyrics = { overlay = "lyrics" },
                            onEqualizer = {
                                // The player has to collapse — it is an overlay
                                // above the NavHost and would cover the screen
                                // being opened — so remember to bring it back.
                                cameFromPlayer = true
                                expanded = false
                                navController.navigate(Equalizer)
                            },
                            onSleepTimer = { overlay = "sleep" },
                            onMore = { menuSong = song },
                            onAddToPlaylist = { addingToPlaylist = song },
                            onOutput = { com.mero.playback.openOutputSwitcher(context) },
                        ),
                        modifier = Modifier.fillMaxSize(),
                    )
                    }
            }
        }

        androidx.compose.animation.AnimatedVisibility(
            friendNote != null,
            Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp),
            enter = fadeIn() + androidx.compose.animation.slideInVertically { it },
            exit = fadeOut() + androidx.compose.animation.slideOutVertically { it },
        ) {
            // The last one stays while the note slides away.
            var shown by remember { mutableStateOf(friendNote) }
            friendNote?.let { shown = it }
            val above = Modifier.padding(bottom = if (expanded) 28.dp else overlayHeight + 8.dp)
            when (val shown = shown) {
                is com.mero.data.friends.FriendNews.Added -> com.mero.ui.friends.FriendNote(shown.who, "${shown.who.name} added ${shown.song.title}", {
                    friends.edits.tryEmit(com.mero.data.friends.Want(0, "remove", shown.who, video = shown.song.video))
                    friendNote = null
                }, above)
                is com.mero.data.friends.FriendNews.Joined -> com.mero.ui.friends.FriendNote(shown.who, "${shown.who.name} joined your music", null, above)
                is com.mero.data.friends.FriendNews.Left -> com.mero.ui.friends.FriendNote(shown.who, "${shown.who.name} left your music", null, above)
                else -> Unit
            }
        }

        val seen = friendsOverview
        if (togetherOpen && together != null && seen != null) {
            fun edit(kind: String, q: com.mero.data.friends.Queued, to: Int = 0) {
                if (together.following) scope.launch { friends.want(kind, video = q.video, to = to)?.let(::say) }
                else friends.edits.tryEmit(com.mero.data.friends.Want(0, kind, together.person, video = q.video, to = to))
            }
            com.mero.ui.friends.TogetherSheet(
                together, seen.me, seen.now, if (together.following) shared?.next.orEmpty() else hostNext,
                liked = if (together.following) shared?.liked == true else friends.liked, control = !controlled,
                com.mero.ui.friends.TogetherActions(
                    onEnd = { together.people.takeIf { !together.following }?.forEach { stopListening(it.id) } ?: stopListening(together.person.id) },
                    onRemovePerson = { stopListening(it.id) },
                    onInvite = { inviting = true },
                    onAddSongs = {
                        addedSongs = emptySet()
                        addingSongs = true
                        overlay = null
                        expanded = false
                        openFrom(SearchRoute)
                    },
                    onControl = { on -> friendAct { setMe(it, control = on) } },
                    onTakeOut = { edit("remove", it) },
                    onMove = { q, to -> edit("move", q, to) },
                ),
            ) { togetherOpen = false }
        }
        if (inviting && seen != null) com.mero.ui.friends.InviteSheet(seen.me, ::shareFriendLink) { inviting = false }
        ownSong?.let { (picked, play) ->
            val host = seen?.following?.host
            if (host == null) ownSong = null
            else com.mero.ui.friends.OwnSongSheet(
                picked, host,
                onAdd = { addToFriend(picked) },
                // The song that starts ends listening along by itself (FriendsController.songChanged).
                onLeave = { leavingForOwn = true; play(); leavingForOwn = false },
            ) { ownSong = null }
        }
        (leftHost ?: endedWith?.host)?.let { host ->
            fun done() { leftHost = null; friends.ended.value = null }
            com.mero.ui.friends.EndedSheet(
                host, if (leftHost != null) 0 else endedWith?.songs ?: 0, left = leftHost != null, canGoBack = ownKept,
                onKeep = {
                    connection.controller?.play()
                    if (toggles["infinite"] != true) current?.let { now -> scope.launch { container.radioRepository.radioFor(now.id, library.taste()).getOrNull()?.let { if (current?.id == now.id) connection.addToQueue(it) } } }
                    done()
                },
                onBack = {
                    friends.edits.tryEmit(com.mero.data.friends.Want(0, "mine", host))
                    done()
                },
            ) { done() }
        }

        // Over the player too: "Not now" is mostly said from its menu, and this is where the way back is.
        SnackbarHost(
            snackbars,
            Modifier.align(Alignment.BottomCenter).padding(bottom = if (expanded || overlay != null) 28.dp else overlayHeight),
        ) { message -> com.mero.ui.friends.FriendNote(null, message.visuals.message, message.visuals.actionLabel?.let { { message.performAction() } }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }

        menuSong?.let { song ->
            SongMenuSheet(
                song = song,
                liked = likedSongs.any { it.id == song.id },
                onPlayNext = { playNext(song) },
                onAddToQueue = {
                    if (!addToFriend(song)) {
                    connection.addToQueue(listOf(song.copy(origin = com.mero.domain.Origin.USER_CHOSE)))
                    say(song.title + " added to the queue")
                    }
                },
                onAddToPlaylist = { addingToPlaylist = song },
                onToggleLike = { scope.launch { library.toggleLiked(song) } },
                downloaded = downloadedSongs.any { it.id == song.id },
                onDownload = {
                    val already = downloadedSongs.any { it.id == song.id }
                    // A download takes a minute and the only feedback available
                    // without a progress UI is saying so at both ends.
                    toast(if (already) "Removing from device" else "Downloading ${song.title} to device")
                    scope.launch(Dispatchers.IO) {
                        if (already) {
                            com.mero.playback.MediaCache.removeDownload(song.id)
                            library.markDownloaded(song, false)
                        } else {
                            runCatching {
                                com.mero.playback.MediaCache.download(
                                    container.downloadDataSourceFactory(context, downloadCodec),
                                    song.id,
                                    sourceUri = song.sourceUri,
                                ) {}
                                downloadFolderUri?.let { folder ->
                                    com.mero.playback.MediaCache.exportDownload(
                                        context = context,
                                        folderUri = android.net.Uri.parse(folder),
                                        videoId = song.id,
                                        title = song.title,
                                        artist = song.artist,
                                    )
                                }
                            }.fold(
                                onSuccess = {
                                    library.markDownloaded(song, true)
                                    withContext(Dispatchers.Main) { toast("Downloaded ${song.title}") }
                                },
                                onFailure = {
                                    com.mero.playback.MediaCache.removeDownload(song.id)
                                    withContext(Dispatchers.Main) {
                                        toast("Download failed: ${it.message}")
                                    }
                                },
                            )
                        }
                    }
                },
                onStartRadio = {
                    scope.launch {
                        container.radioRepository.radioFor(song.id, library.taste())
                            .onSuccess { playFrom(song, listOf(song) + it, "Radio") }
                    }
                },
                onGoToArtist = {
                    scope.launch {
                        container.searchRepository.searchItems(song.artist, SearchResultType.Artist)
                            .onSuccess { artists ->
                                val best = artists.firstOrNull()
                                if (best != null) {
                                    navController.navigate(ArtistRoute(best.browseId ?: best.id)) {
                                        launchSingleTop = true
                                    }
                                } else {
                                    query = song.artist
                                    openFrom(SearchRoute)
                                }
                            }
                            .onFailure {
                                query = song.artist
                                openFrom(SearchRoute)
                            }
                    }
                },
                onShare = {
                    // A card with the cover, the name and Mero's logo, and under it Mero's own link: it
                    // opens Mero on a phone that has it, and YouTube Music on any other (see ShareLink).
                    scope.launch { com.mero.ui.components.shareSong(context, song) }
                },
                onClose = { menuSong = null },
                shown = menuShown,
                onNotNow = if (song.origin == com.mero.domain.Origin.AUTO_QUEUE || song.origin == com.mero.domain.Origin.MIX) {
                    {
                        val until = System.currentTimeMillis() + com.mero.data.NotNow.DAYS * 86_400_000L
                        com.mero.data.NotNow.set(container.settings, song.id, until)
                        takeOut(song)
                        val day = java.text.SimpleDateFormat("d MMMM", java.util.Locale.getDefault()).format(java.util.Date(until))
                        sayWithUndo(song.title.substringBefore(" (") + " is hidden from suggestions until " + day) { com.mero.data.NotNow.set(container.settings, song.id, 0) }
                    }
                } else {
                    null
                },
                onNotInterested = if (song.origin == com.mero.domain.Origin.AUTO_QUEUE || song.origin == com.mero.domain.Origin.MIX) {
                    {
                        com.mero.data.Nopes.mark(container.settings, song.id, com.mero.data.primaryArtist(song), System.currentTimeMillis())
                        takeOut(song)
                        say("Mero won't suggest this again")
                    }
                } else {
                    null
                },
                onRemoveFromPlaylist = menuFrom?.let { playlistId ->
                    {
                        val name = playlistName(playlistId)
                        scope.launch {
                            library.removeFromPlaylist(playlistId, song.id)
                            toast("Removed from $name")
                        }
                    }
                },
            )
        }

        SlidingSheet(addingAll) { (title, songs) ->
            AddToPlaylistSheet(
                what = "${songs.size} songs from $title",
                playlists = playlists,
                onAdd = { playlistId ->
                    val name = playlistName(playlistId)
                    scope.launch {
                        val added = library.addToPlaylist(playlistId, songs)
                        toast(if (added == 0) "Already all in $name" else "Added $added to $name")
                    }
                    addingAll = null
                },
                onCreateAndAdd = { name ->
                    scope.launch {
                        val id = library.createPlaylist(name)
                        library.addToPlaylist(id, songs)
                        toast("Added to ${name.trim()}")
                    }
                    addingAll = null
                },
                onClose = { addingAll = null },
            )
        }

        SlidingSheet(addingToPlaylist) { song ->
            AddToPlaylistSheet(
                what = song.title,
                playlists = playlists,
                onAdd = { playlistId ->
                    addSongTo(playlistId, song)
                    addingToPlaylist = null
                },
                onCreateAndAdd = { name ->
                    scope.launch {
                        val id = library.createPlaylist(name)
                        library.addToPlaylist(id, song)
                        toast("Added to ${name.trim()}")
                    }
                    addingToPlaylist = null
                },
                onClose = { addingToPlaylist = null },
            )
        }

        if (song != null) {
            SlidingSheet(overlay) { sheet ->
            when (sheet) {
                "queue" -> QueueSheet(
                    current = song,
                    position = positionOf,
                    queue = queue,
                    top = {
                        together?.let {
                            com.mero.ui.friends.TogetherPill(it, it.line, { togetherOpen = true }, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).fillMaxWidth())
                        }
                    },
                    addedBy = { song -> addedBy[song.id]?.takeIf { it.id != friendsOverview?.me?.id } },
                    onClose = { overlay = null },
                    // Queue edits go to the player's timeline; the DB copy
                    // follows so the queue survives a cold start.
                    onClear = {
                        connection.controller?.let { c ->
                            for (i in c.mediaItemCount - 1 downTo c.currentMediaItemIndex + 1) {
                                c.removeMediaItem(i)
                            }
                        }
                        scope.launch { library.clearQueue() }
                    },
                    onPlay = { picked ->
                        connection.controller?.let { c ->
                            val at = (c.currentMediaItemIndex + 1 until c.mediaItemCount)
                                .firstOrNull { c.getMediaItemAt(it).mediaId == picked.id }
                            // Picking from the queue is choosing: mark it before jumping to it.
                            val chosen = picked.copy(origin = com.mero.domain.Origin.USER_CHOSE)
                            if (at != null) {
                                c.replaceMediaItem(at, com.mero.playback.mediaItemFor(chosen))
                                c.seekTo(at, 0L)
                            } else {
                                playFrom(chosen, queue, playSource)
                            }
                        }
                        overlay = null
                    },
                    onRemove = { removed ->
                        connection.controller?.let { c ->
                            (c.currentMediaItemIndex + 1 until c.mediaItemCount)
                                .firstOrNull { c.getMediaItemAt(it).mediaId == removed.id }
                                ?.let(c::removeMediaItem)
                        }
                        scope.launch { library.removeFromQueue(removed.id) }
                    },
                    onReorder = { reordered ->
                        connection.controller?.let { c ->
                            val base = c.currentMediaItemIndex + 1
                            for (i in c.mediaItemCount - 1 downTo base) c.removeMediaItem(i)
                            c.addMediaItems(reordered.map { mediaItemFor(it) })
                        }
                        queue = reordered
                        scope.launch { library.reorderQueue(reordered) }
                    },
                )

                "sleep" -> SleepTimerSheet(
                    remainingSec = sleepRemaining,
                    stopAfterTrack = sleepAfterTrack,
                    onPick = { minutes -> container.sleepTimer.start(minutes) },
                    onStopAfterTrack = { container.sleepTimer.stopAfterCurrentTrack() },
                    onCancel = { container.sleepTimer.cancel() },
                    onClose = { overlay = null },
                )

                "lyrics" -> LyricsSheet(
                    song = song,
                    positionMs = { connection.controller?.currentPosition ?: 0L },
                    lyrics = lyrics,
                    loading = lyricsLoading,
                    textScale = lyricsScale,
                    onTextScale = {
                        lyricsScale = it
                        container.settings.putFloat(SettingsStore.LYRICS_SCALE, it)
                    },
                    onClose = { overlay = null },
                    onSeek = { ms ->
                        position.intValue = (ms / 1000).toInt()
                        connection.controller?.let { c ->
                            c.seekTo(ms)
                            // Tapping a line means "sing me this bit".
                            if (!c.isPlaying) c.play()
                        }
                    },
                    onSearch = { query ->
                        scope.launch {
                            lyricsLoading = true
                            val found = container.lyricsRepository.search(song, query)
                            if (!found.isEmpty) lyrics = found else toast("Nothing found for \"$query\". Try fewer words?")
                            lyricsLoading = false
                        }
                    },
                )
            }
            }
        }
        }
    }
}

/**
 * How long the track actually is: what the player reports once it knows, and
 * the catalogue metadata only until then.
 */
private fun effectiveDuration(playerDurationSec: Int, song: Song): Int =
    if (playerDurationSec > 0) playerDurationSec else song.durationSec

private val PageIn = fadeIn(tween(com.mero.ui.components.Motion.Page, easing = com.mero.ui.components.Motion.Glide))
private val PageOut = fadeOut(tween(com.mero.ui.components.Motion.Press))
private val PageSlide = tween<androidx.compose.ui.unit.IntOffset>(com.mero.ui.components.Motion.Page, easing = com.mero.ui.components.Motion.Glide)
private val TABS = listOf(Home::class, SearchRoute::class, Library::class, SettingsRoute::class)

private fun androidx.compose.animation.AnimatedContentTransitionScope<androidx.navigation.NavBackStackEntry>.betweenTabs() =
    listOf(initialState, targetState).all { entry -> TABS.any { entry.destination.hasRoute(it) } }

private const val FIRST_BATCH = 2
private const val NEXT_BATCH = 3

private data class NavItem(
    val label: String,
    val selectedIcon: androidx.compose.ui.graphics.vector.ImageVector,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val route: Any,
    val routeClass: kotlin.reflect.KClass<*>,
)

/**
 * The tracks after the current one. Read straight off the player's timeline in
 * index order; when shuffle is on the timeline itself is what the player will
 * follow, so this stays an honest picture of what is coming.
 */
private fun upcomingFrom(
    controller: androidx.media3.session.MediaController,
    known: Map<String, Song>,
): List<Song> = buildList {
    for (i in (controller.currentMediaItemIndex + 1) until controller.mediaItemCount) {
        val item = controller.getMediaItemAt(i)
        // songFrom keeps a podcast's or local file's address: this list is
        // saved as the queue, and a song rebuilt without it would be stored
        // as if it were a YouTube id.
        add(com.mero.playback.queuedSong(item, known))
    }
}

/** Newline. Separates persisted recent searches, which never contain one. */
private const val NL = "\n"

/**
 * How long a search query outlives the last keystroke.
 *
 * Long enough to survive playing a couple of songs and coming back; short
 * enough that it is gone by the time you have forgotten typing it.
 */
private const val SEARCH_FORGET_MS = 15L * 60 * 1000
/** Settings key for the songs mixes showed lately (Freshness.kt `Served`). */
private const val SERVED_KEY = "mix_served"
/** Settings key for the covers on Search's tiles (TileArt.kt). */
private const val TILE_ART_KEY = "tile_art"

/** One hour of no interaction. */
private const val INACTIVITY_PAUSE_MS = 60L * 60 * 1000

/** What the liked songs are called when they are what plays. */
private val LIKED_SOURCES = setOf("Liked", "Liked songs", "Your favourites")

/** The line under the seek bar while music is shared: what is wrong, if anything is, or else what comes next. */
private fun playerNote(
    with: com.mero.data.friends.Together,
    o: com.mero.data.friends.FriendsOverview?,
    shared: com.mero.data.friends.Shared?,
    hostNext: List<com.mero.data.friends.Queued>,
    lost: Boolean,
    hostLiked: Boolean,
    onLeave: () -> Unit,
): com.mero.ui.player.PlayerNote? {
    val host = with.person
    if (with.following) {
        if (lost) return com.mero.ui.player.PlayerNote("No internet right now", "You'll jump back to where ${host.name} is", icon = Icons.Rounded.CloudOff, action = "Leave" to onLeave)
        if (shared?.aloneUntil != null) return com.mero.ui.player.PlayerNote("This one is only on ${host.name}'s phone", "You'll hear the next song", icon = Icons.Rounded.PhoneAndroid, until = shared.aloneUntil)
        if (shared?.paused == true) return com.mero.ui.player.PlayerNote("${host.name} paused the music", "It carries on when ${host.name} does", who = host)
    }
    val next = (if (with.following) shared?.next else hostNext)?.firstOrNull() ?: return null
    val from = com.mero.data.friends.songFrom(next.by, o?.me?.id ?: 0, host.takeIf { with.following }, with.people, if (with.following) shared?.liked == true else hostLiked)
    return com.mero.ui.player.PlayerNote("Next: ${next.title}", from, cover = next.thumb)
}

/**
 * What Mero does out of the box, before anyone has changed anything.
 *
 * One place, so [SettingsStore] can fall back to it per key rather than
 * carrying a second copy of the same decisions.
 */
private val TOGGLE_DEFAULTS = mapOf(
    SettingsStore.NOTE_STARTS to true, SettingsStore.NOTE_ASKS to true, SettingsStore.NOTE_JOINS to true,
    SettingsStore.NOTE_ADDS to true, SettingsStore.NOTE_UPDATES to true,
    "glass" to false, "dynamic" to false, "dark" to true, "amoled" to false, "wifi" to true,
    "norm" to false, "silence" to false, "spatial" to false,
    // On by default: music that stops dead at the end of a queue is the more
    // surprising behaviour of the two.
    "infinite" to true, "autopause" to false,
    // On: presets play at matched loudness (EqDesign.autoPreampDb) instead of a bass boost just being louder.
    "eqmatch" to true,
    // On: a reel or a voice note ending the music for good was reported as a bug.
    com.mero.playback.RESUME_AFTER_TOGGLE to true,
    // On: the new recommendation engine. Off falls back to the one shipped in 1.13.
    SettingsStore.RECOMMENDER_V2 to true,
)

/**
 * Where the folder picker opens.
 *
 * Android refuses to grant tree access to the top level of storage or to the
 * Download folder, and the picker starts at the top level — so the obvious
 * action, opening it and pressing "Use this folder", is exactly the one that
 * fails. Starting inside Music lands somewhere that is actually allowed.
 */
private val MUSIC_FOLDER_URI: android.net.Uri = android.provider.DocumentsContract.buildDocumentUri(
    "com.android.externalstorage.documents",
    "primary:Music",
)

/** "primary:Music/Mero" -> "Music/Mero", for showing which folder was chosen. */
internal fun downloadFolderLabel(treeUri: String?): String? = treeUri
    ?.let { android.net.Uri.parse(it).lastPathSegment }
    ?.substringAfter(':', "")
    ?.takeIf { it.isNotBlank() }

/**
 * The stored theme choice, or the nearest thing to it.
 *
 * Before there were three options this was one boolean, so anyone upgrading
 * has a `toggle_dark` and no `theme_mode`. Reading that boolean rather than
 * defaulting them to System keeps the app looking the way they left it; only
 * someone with neither — a fresh install — follows the phone.
 */
private fun readThemeMode(settings: SettingsStore): ThemeMode {
    val stored = settings.string(SettingsStore.THEME_MODE, "")
    if (stored.isNotBlank()) {
        return runCatching { ThemeMode.valueOf(stored) }.getOrDefault(ThemeMode.System)
    }
    if (settings.has("toggle_dark")) {
        return if (settings.boolean("toggle_dark", true)) ThemeMode.Dark else ThemeMode.Light
    }
    return ThemeMode.System
}

/**
 * "12 Sep 2026 · 1 hr 4 min" — what a podcast list shows under each episode.
 * Either half is dropped when the feed did not say.
 */
internal fun episodeLine(publishedAt: Long?, durationSec: Int): String {
    val date = publishedAt?.let {
        java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date(it))
    }
    val length = when {
        durationSec <= 0 -> null
        durationSec >= 3600 -> "${durationSec / 3600} hr ${(durationSec % 3600) / 60} min"
        else -> "${(durationSec + 59) / 60} min"
    }
    return listOfNotNull(date, length).joinToString(" · ").ifEmpty { "Episode" }
}

/** What a failed search says. The exception text is for logs, not people. */
private fun searchFailureText(e: Throwable): String = when (e) {
    is java.net.UnknownHostException, is java.net.ConnectException ->
        "You're offline. Check Wi-Fi or mobile data."
    is java.net.SocketTimeoutException -> "The connection is too slow right now."
    else -> e.message ?: "Something went wrong on the other end."
}
