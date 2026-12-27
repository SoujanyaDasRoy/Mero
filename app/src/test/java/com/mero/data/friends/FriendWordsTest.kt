package com.mero.data.friends

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FriendWordsTest {
    private fun p(name: String) = Person(name.hashCode().toLong(), name, null)

    @Test
    fun `who is listening along, however many`() {
        assertNull(listeningWithYou(emptyList()))
        assertEquals("Asha is listening with you", listeningWithYou(listOf(p("Asha"))))
        assertEquals("Asha and Dev are listening with you", listeningWithYou(listOf(p("Asha"), p("Dev"))))
        assertEquals("Asha and 2 others are listening with you", listeningWithYou(listOf(p("Asha"), p("Dev"), p("Mita"))))
    }

    private fun overview(listeners: List<Person> = emptyList(), following: Following? = null) =
        FriendsOverview(0, FriendsMe("abcdefgh", null, null, true), emptyList(), emptyList(), emptyList(), emptyList(), listeners, following)

    @Test
    fun `whom this phone listens with, from either side`() {
        assertNull(overview().together())
        assertNull("only asked so far", overview(following = Following(p("Asha"), false)).together())
        assertEquals(Together(p("Asha"), "Listening with Asha", following = true), overview(listOf(p("Dev")), Following(p("Asha"), true)).together())
        assertEquals(Together(p("Dev"), "Dev is listening with you", following = false), overview(listOf(p("Dev"))).together())
    }

    @Test
    fun `how long ago, in words`() {
        val min = 60_000L
        assertEquals("just now", ago(-5))
        assertEquals("20 min ago", ago(20 * min))
        assertEquals("3 h ago", ago(3 * 60 * min + 5))
        assertEquals("yesterday", ago(30 * 60 * min))
        assertEquals("2 days ago", ago(49 * 60 * min))
    }
}
