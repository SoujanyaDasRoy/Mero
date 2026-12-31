package com.mero.data.friends

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedQueueTest {
    private val riya = Person(1, "Riya", null)
    private val arun = Person(2, "Arun", null)

    @Test fun friendsSongsComeBeforeTheHostsOwnInTheOrderTheyWereAdded() {
        assertEquals(0, friendSpot(listOf("own1", "own2"), emptySet()))
        assertEquals(2, friendSpot(listOf("f1", "f2", "own1"), setOf("f1", "f2")))
        assertEquals("one the host moved down does not count", 1, friendSpot(listOf("f1", "own1", "f2"), setOf("f1", "f2")))
        assertEquals(0, friendSpot(emptyList(), setOf("f1")))
    }

    @Test fun aFriendTakesBackTheirOwnSongOnlyUnlessTheyMayControl() {
        val added = mapOf("a" to riya)
        assertTrue(allowed(Want(1, "remove", riya, video = "a"), added, control = false))
        assertFalse(allowed(Want(1, "remove", arun, video = "a"), added, control = false))
        assertFalse(allowed(Want(1, "remove", arun, video = "own"), added, control = false))
        assertTrue(allowed(Want(1, "remove", arun, video = "a"), added, control = true))
        assertTrue(allowed(Want(1, "add", arun), added, control = false))
        assertFalse("switched off since they pressed it", allowed(Want(1, "next", arun), added, control = false))
    }

    @Test fun whoIsHere() {
        assertNull(withNames(emptyList()))
        assertEquals("With Riya", withNames(listOf(riya)))
        assertEquals("With Riya and Arun", withNames(listOf(riya, arun)))
        assertEquals("With Riya and 2 more", withNames(listOf(riya, arun, Person(3, "Meher", null))))
    }

    @Test fun aChangedQueueIsToldOnlyWhileSomeoneListens() {
        val next = listOf(Queued("a", "A", "", null, 0, null))
        val sent = Sent("s", 5_000, true, 0, emptyList())
        assertTrue(PresenceReporter.shouldSend(sent, "s", 6_000, true, 1_000, 1, next))
        assertFalse(PresenceReporter.shouldSend(sent, "s", 6_000, true, 1_000, 0, next))
        assertTrue("a paused host's queue too", PresenceReporter.shouldSend(sent.copy(playing = false), "s", 5_000, false, 1_000, 1, next))
    }

    @Test fun whatHappenedSinceTheLastLook() {
        fun o(listeners: List<Person> = emptyList(), asks: List<Person> = emptyList()) =
            FriendsOverview(0, FriendsMe("c", null, null, true), emptyList(), emptyList(), emptyList(), asks, listeners, null)
        val seen = Arrivals()
        assertEquals("whoever is here at the first look is not news", emptyList<FriendNews>(), seen.look(o(listOf(riya))))
        assertEquals(listOf(FriendNews.Joined(arun)), seen.look(o(listOf(riya, arun))))
        assertEquals(emptyList<FriendNews>(), seen.look(o(listOf(riya, arun))))
        assertEquals("a question waits, so it is asked even at the first look", listOf(FriendNews.Asks(arun)), Arrivals().look(o(asks = listOf(arun))))
        assertEquals(listOf(FriendNews.Left(arun)), seen.look(o(listOf(riya))))
        assertEquals("came back", listOf(FriendNews.Joined(arun)), seen.look(o(listOf(riya, arun))))
        assertEquals("put out by this person, so they know", emptyList<FriendNews>(), seen.look(o(listOf(riya)), removed = setOf(arun.id)))
    }
}
