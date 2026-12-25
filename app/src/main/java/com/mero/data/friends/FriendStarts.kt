package com.mero.data.friends

/** A friend silent for less than this is still in the same sitting: starting again is not news. */
private const val QUIET_MS = 30 * 60_000L

/**
 * Which friends have just started playing, for saying so once. Whoever plays already at the first look is not news
 * (Home shows them), nor is a pause, a new song, or a friend already listening together with this person.
 */
class FriendStarts {
    private val lastLive = HashMap<Long, Long>()
    private var looked = false

    fun look(o: FriendsOverview): List<Friend> {
        val together = o.listeners.map { it.id } + listOfNotNull(o.following?.host?.id)
        val live = o.friends.filter(o::isLive)
        val started = live.filter { f -> looked && f.id !in together && lastLive[f.id]?.let { o.now - it < QUIET_MS } != true }
        live.forEach { lastLive[it.id] = o.now }
        looked = true
        return started
    }
}
