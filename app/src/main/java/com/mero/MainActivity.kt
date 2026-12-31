package com.mero

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.mero.ui.MeroApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Single activity. Compose and Navigation Compose assume it, and multiple
 * activities would destroy the persistent player on every transition —
 * docs/architecture.md, Part 2.
 */
class MainActivity : ComponentActivity() {

    /** An audio file another app asked Mero to open, until the UI has played it. */
    private val openedAudio = MutableStateFlow<Uri?>(null)

    /** A song a tapped reminder asked to play, until the UI has played it. */
    private val remindedSong = MutableStateFlow<String?>(null)

    /** A friend whose notification said Join, until the UI has joined them. */
    private val joinFriend = MutableStateFlow<Long?>(null)

    /** Set when the update notification was tapped, until Settings is shown. */
    private val openUpdate = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Not on a restore: the intent that opened a file is still attached
        // after a rotation, and replaying the file every time would be wrong.
        if (savedInstanceState == null) {
            openedAudio.value = audioFrom(intent)
            remindedSong.value = remindedFrom(intent)
            openUpdate.value = wantsUpdate(intent)
            joinFriend.value = friendFrom(intent)
            playFromSearch(intent)
        }
        setContent {
            MeroApp(
                openedAudio = openedAudio,
                onOpenedHandled = { openedAudio.value = null },
                remindedSong = remindedSong,
                onRemindedHandled = { remindedSong.value = null },
                openUpdate = openUpdate,
                onOpenUpdateHandled = { openUpdate.value = false },
                joinFriend = joinFriend,
                onJoinFriendHandled = { joinFriend.value = null },
            )
        }
    }

    /** singleTask: a file opened while Mero is running arrives here, not in onCreate. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        audioFrom(intent)?.let { openedAudio.value = it }
        remindedFrom(intent)?.let { remindedSong.value = it }
        if (wantsUpdate(intent)) openUpdate.value = true
        friendFrom(intent)?.let { joinFriend.value = it }
        playFromSearch(intent)
    }

    /**
     * A spoken "play X on Mero". Handed to the playback service as a search
     * request, the same way Android Auto hands it over, so there is one place
     * that turns words into music (MeroPlaybackService.playFromVoice). An empty
     * query — "play music on Mero" — carries on where things stopped.
     */
    private fun playFromSearch(intent: Intent?) {
        if (intent?.action != android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        val query = intent.getStringExtra(android.app.SearchManager.QUERY).orEmpty()
        val token = androidx.media3.session.SessionToken(
            this,
            android.content.ComponentName(this, com.mero.playback.MeroPlaybackService::class.java),
        )
        val future = androidx.media3.session.MediaController.Builder(this, token).buildAsync()
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller.setMediaItem(
                androidx.media3.common.MediaItem.Builder()
                    .setRequestMetadata(
                        androidx.media3.common.MediaItem.RequestMetadata.Builder().setSearchQuery(query).build(),
                    )
                    .build(),
            )
            controller.prepare()
            controller.play()
            // Released once the request is on its way; the app's own
            // controller follows whatever the service then plays.
            android.os.Handler(mainLooper).postDelayed({ controller.release() }, 5_000)
        }, androidx.core.content.ContextCompat.getMainExecutor(this))
    }

    /** Reminders wait until Mero has gone unopened for a while; this is the clock. */
    override fun onStart() {
        super.onStart()
        (application as MeroApplication).container.live.onScreen.value = true
        val container = (application as MeroApplication).container
        container.settings.putLong(com.mero.data.SettingsStore.LAST_OPENED, System.currentTimeMillis())
        // Pick up what friends changed in group playlists while Mero was in the background.
        container.appScope.launch { container.groupSync.syncAll() }
        container.appScope.launch {
            container.startMeroId()
            container.tasteSharing.refresh()
        }
    }

    private fun wantsUpdate(intent: Intent?): Boolean =
        intent?.getBooleanExtra(com.mero.data.EXTRA_OPEN_UPDATE, false) == true

    private fun friendFrom(intent: Intent?): Long? =
        intent?.getLongExtra(com.mero.playback.FriendNotes.EXTRA_JOIN, 0)?.takeIf { it > 0 }

    private fun remindedFrom(intent: Intent?): String? =
        intent?.getStringExtra(com.mero.data.SongReminderWorker.EXTRA_PLAY_SONG)?.takeIf { it.isNotBlank() }

    /**
     * A new app icon is switched here, on the way out, not when it is picked:
     * disabling the launcher alias this task was started from makes Android
     * close the task, which on the Settings screen looks exactly like a crash.
     */
    override fun onStop() {
        (application as MeroApplication).container.live.onScreen.value = false
        super.onStop()
        if (isChangingConfigurations) return
        com.mero.ui.settings.AppIcon.applyPending(this)
        // The library's automatic backup, if a folder was chosen and the last one is old enough.
        val container = (application as MeroApplication).container
        val context = applicationContext
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { com.mero.data.AutoBackup.runIfDue(context, container) }
        }
    }

    /**
     * What Mero was asked to open: a file or link another app handed over (VIEW), or the first link in
     * text shared to Mero (SEND). Sharing a YouTube Music link to Mero from any app is the way that
     * always works: Android opens a tapped music.youtube.com link in YouTube Music, which owns it.
     */
    private fun audioFrom(intent: Intent?): Uri? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            ?.let { Regex("https?://\\S+").find(it)?.value }
            ?.let(Uri::parse)
        else -> null
    }
}
