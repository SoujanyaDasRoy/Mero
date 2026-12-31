package com.mero.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.mero.MeroApplication
import com.mero.data.SettingsStore
import com.mero.data.friends.FriendNews
import com.mero.data.friends.FriendsController
import com.mero.data.friends.Person
import com.mero.data.friends.Want
import com.mero.data.live.LiveLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Whether this person wants to hear of [news]; each kind has its own switch in Settings. */
fun SettingsStore.wants(news: FriendNews): Boolean = boolean(
    "toggle_" + when (news) {
        is FriendNews.Started -> SettingsStore.NOTE_STARTS
        is FriendNews.Asks -> SettingsStore.NOTE_ASKS
        is FriendNews.Joined, is FriendNews.Left -> SettingsStore.NOTE_JOINS
        is FriendNews.Added -> SettingsStore.NOTE_ADDS
    },
    true,
)

/** What friends do, as notifications, while Mero is not on screen (there, a card says it). */
class FriendNotes(
    private val context: Context,
    private val settings: SettingsStore,
    private val friends: FriendsController,
    private val live: LiveLink,
    private val scope: CoroutineScope,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun start() {
        scope.launch { friends.news.collect { if (!live.onScreen.value && settings.wants(it)) show(it) } }
        // Answered on another device, or taken back: the question goes away.
        scope.launch {
            var asking = emptySet<Long>()
            friends.overview.map { o -> o?.listenAsks.orEmpty().map { it.id }.toSet() }.distinctUntilChanged().collect { now ->
                (asking - now).forEach { manager.cancel(ASK, it.toInt()) }
                asking = now
            }
        }
    }

    private suspend fun show(news: FriendNews) {
        when (news) {
            is FriendNews.Started -> {
                val song = news.who.presence ?: return
                val key = "friend_told_" + news.who.id
                val now = System.currentTimeMillis()
                if (now - settings.long(key, 0) < EVERY_MS) return
                settings.putLong(key, now)
                val join = open(news.who.id)
                post(
                    STARTED, news.who.id, "${news.who.name} is listening to music", listOf(song.title, song.artist).filter { it.isNotBlank() }.joinToString(", "),
                    cover(song.thumb), join, listOf((if (news.who.open) "Join" else "Ask to join") to join, "Not now" to act(DISMISS, STARTED, news.who.id)),
                )
            }
            is FriendNews.Asks -> post(
                ASK, news.who.id, "${news.who.name} wants to listen with you", "They'll hear what you play", null, open(null),
                listOf("Let them" to act(ALLOW, ASK, news.who.id), "Not now" to act(DECLINE, ASK, news.who.id)),
            )
            is FriendNews.Added -> post(
                ADDED, news.who.id, "${news.who.name} added ${news.song.title}", if (friends.upNext.value.firstOrNull()?.video == news.song.video) "Plays next" else "In your queue",
                cover(news.song.thumb), open(null), listOf("Undo" to act(UNDO, ADDED, news.who.id, news.song.video)), quiet = true,
            )
            is FriendNews.Joined -> came(news.who, "joined")
            is FriendNews.Left -> came(news.who, "left")
        }
    }

    private fun came(who: Person, did: String) {
        val n = friends.overview.value?.listeners?.size ?: 0
        val line = when (n) { 0 -> "Nobody is listening with you now"; 1 -> "1 friend is listening"; else -> "$n friends are listening" }
        post(CAME, who.id, "${who.name} $did your music", line, null, open(null), emptyList(), quiet = true)
    }

    private fun post(tag: String, id: Long, title: String, line: String, picture: Bitmap?, tap: PendingIntent, buttons: List<Pair<String, PendingIntent>>, quiet: Boolean = false) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val channel = if (quiet) "friends_quiet" else "friends"
        manager.createNotificationChannel(
            NotificationChannel(channel, if (quiet) "Friends joining and adding songs" else "Friends", if (quiet) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT),
        )
        val note = Notification.Builder(context, channel).setSmallIcon(com.mero.R.drawable.ic_stat_mero).setContentTitle(title).setContentText(line)
            .setLargeIcon(picture).setContentIntent(tap).setAutoCancel(true)
        buttons.forEach { (label, does) -> note.addAction(Notification.Action.Builder(null, label, does).build()) }
        manager.notify(tag, id.toInt(), note.build())
    }

    /** Opens Mero, joining friend [join] on the way when there is one. */
    private fun open(join: Long?) = PendingIntent.getActivity(
        context, join?.toInt() ?: -1,
        Intent().setClassName(context, "com.mero.MainActivity").apply { if (join != null) putExtra(EXTRA_JOIN, join) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun act(what: String, tag: String, who: Long, video: String? = null) = PendingIntent.getBroadcast(
        context, who.toInt(),
        Intent(context, FriendNoteReceiver::class.java).setAction(what).putExtra(TAG, tag).putExtra(WHO, who).putExtra(VIDEO, video),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private suspend fun cover(url: String?): Bitmap? = url?.let {
        runCatching { SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(it).size(256).allowHardware(false).build()).image?.toBitmap() }.getOrNull()
    }

    companion object {
        const val EXTRA_JOIN = "com.mero.JOIN_FRIEND"
        internal const val ALLOW = "allow"
        internal const val DECLINE = "decline"
        internal const val UNDO = "undo"
        internal const val DISMISS = "dismiss"
        internal const val TAG = "tag"
        internal const val WHO = "who"
        internal const val VIDEO = "video"
        private const val ASK = "friend-ask"
        private const val STARTED = "friend-started"
        private const val ADDED = "friend-added"
        private const val CAME = "friend-came"
        /** A friend who plays all day is worth one word every few hours. */
        private const val EVERY_MS = 3 * 60 * 60_000L
    }
}

/** The buttons on a friend's notification. */
class FriendNoteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val who = intent.getLongExtra(FriendNotes.WHO, 0)
        context.getSystemService(NotificationManager::class.java).cancel(intent.getStringExtra(FriendNotes.TAG), who.toInt())
        val container = (context.applicationContext as MeroApplication).container
        if (intent.action == FriendNotes.UNDO) {
            container.friends.edits.tryEmit(Want(0, "remove", Person(0, "", null), video = intent.getStringExtra(FriendNotes.VIDEO)))
            return
        }
        if (intent.action == FriendNotes.DISMISS) return
        val wait = goAsync()
        container.appScope.launch {
            try {
                if (intent.action == FriendNotes.ALLOW) container.friends.act { allowListen(it, who) } else container.friends.act { endListen(it, who) }
            } finally {
                wait.finish()
            }
        }
    }
}
