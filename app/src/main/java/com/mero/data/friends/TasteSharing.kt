package com.mero.data.friends

import com.mero.data.FriendsTaste
import com.mero.data.SettingsStore
import com.mero.data.runCatchingCancellable
import com.mero.data.summaryOf
import com.mero.data.LibraryRepository
import com.mero.domain.Song
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * "Help suggest songs to friends", off until the person turns it on. While it is on, this phone tells the site what it plays
 * most (see [summaryOf]) twice a day at most, and gets friends' added together, without names. Turning it off deletes what
 * was shared; if the site cannot be reached then, it is asked again at the next chance.
 */
class TasteSharing(
    private val settings: SettingsStore,
    private val api: FriendsApi,
    private val token: () -> String?,
    private val library: () -> LibraryRepository,
    private val names: suspend (List<String>) -> Result<List<Song>>,
) {
    private val oneAtATime = Mutex()
    val on: Boolean get() = settings.boolean(ON, false)

    /** Friends' songs as last heard; nothing while it is off. */
    @Volatile var friends: FriendsTaste = if (on) FriendsTaste.parse(settings.string(HEARD, "")) else FriendsTaste()
        private set

    /** What went wrong, in a sentence, or null. */
    suspend fun set(share: Boolean): String? {
        if (share && token() == null) return "This needs a Mero ID. Set one up in Settings, under Mero ID."
        settings.putBoolean(ON, share)
        settings.putBoolean(DELETE, !share)
        if (!share) forget()
        val failed = refresh(force = true).isFailure
        return if (!failed) null else if (share) "Couldn't reach Mero. It will try again later." else "Turned off. What was shared goes as soon as Mero can be reached."
    }

    suspend fun refresh(force: Boolean = false): Result<Unit> = oneAtATime.withLock {
        runCatchingCancellable {
            val t = token() ?: return@runCatchingCancellable
            if (settings.boolean(DELETE, false)) {
                api.deleteTaste(t)
                settings.putBoolean(DELETE, false)
            }
            val now = System.currentTimeMillis()
            if (!on || !force && now - settings.long(AT, 0) < EVERY_MS) return@runCatchingCancellable
            val taste = library().taste()
            api.putTaste(t, summaryOf(taste, now))
            val heard = api.friendsTaste(t)
            val new = heard.songs.entries.sortedByDescending { it.value }.map { it.key }.filter { it !in taste.knownSongs }.take(NAMED)
            val named = if (new.isEmpty()) emptyList() else names(new).getOrDefault(emptyList())
            if (!on) return@runCatchingCancellable // turned off meanwhile
            friends = heard.copy(known = named.associateBy { it.id })
            settings.putString(HEARD, friends.toJson().toString())
            settings.putLong(AT, now)
        }
    }

    private fun forget() {
        friends = FriendsTaste()
        settings.putString(HEARD, "")
        settings.putLong(AT, 0)
    }

    private companion object {
        const val ON = "share_taste"
        const val DELETE = "share_taste_delete"
        const val HEARD = "friends_taste"
        const val AT = "friends_taste_at"
        const val EVERY_MS = 12 * 3_600_000L
        const val NAMED = 20
    }
}
