package com.mero.data.friends

import org.junit.Assert.assertEquals
import org.junit.Test

/** Saying "Asha is playing" once, when they start, and not every time they pause or change songs. */
class FriendStartsTest {
    private val minute = 60_000L

    private fun at(now: Long, vararg playing: Long, following: Long? = null, listeners: List<Long> = emptyList()) = FriendsOverview(
        now = now,
        me = FriendsMe("abcdefgh", null, null, true),
        friends = listOf(1L, 2L).map { id ->
            Friend(id, "Friend $id", null, true, Presence("video$id", "Song", "Artist", null, 200_000, 0, id in playing, now))
        },
        incoming = emptyList(),
        outgoing = emptyList(),
        listenAsks = emptyList(),
        listeners = listeners.map { Person(it, "Friend $it", null) },
        following = following?.let { Following(Person(it, "Friend $it", null), true) },
    )

    private fun FriendStarts.ids(o: FriendsOverview) = look(o).map { it.id }

    @Test
    fun `whoever plays already when Mero opens is not announced`() {
        assertEquals(emptyList<Long>(), FriendStarts().ids(at(0, 1)))
    }

    @Test
    fun `a friend who starts is announced once`() {
        val s = FriendStarts()
        s.look(at(0))
        assertEquals(listOf(1L), s.ids(at(minute, 1)))
        assertEquals(emptyList<Long>(), s.ids(at(2 * minute, 1)))
    }

    @Test
    fun `a pause is not a new start, a long silence is`() {
        val s = FriendStarts()
        s.look(at(0, 1))
        s.look(at(10 * minute))
        assertEquals(emptyList<Long>(), s.ids(at(20 * minute, 1)))
        s.look(at(30 * minute))
        assertEquals(listOf(1L), s.ids(at(51 * minute, 1)))
    }

    @Test
    fun `nothing about the friend already listening together, on either side`() {
        val s = FriendStarts()
        s.look(at(0))
        assertEquals(emptyList<Long>(), s.ids(at(minute, 1, 2, following = 1, listeners = listOf(2))))
    }
}
