package com.mero.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayHistoryTest {

    @Test fun `what was played stays before the new songs`() {
        val q = queueWithHistory(played = listOf("a", "b"), context = listOf("x", "y", "z"), start = 0)
        assertEquals(listOf("a", "b", "x", "y", "z"), q.items)
        assertEquals(2, q.startIndex)
    }

    @Test fun `songs before the tapped one in a list were not played, so they are not in the past`() {
        val q = queueWithHistory(played = listOf("a"), context = listOf("w", "x", "y"), start = 1)
        assertEquals(listOf("a", "x", "y"), q.items)
        assertEquals(1, q.startIndex)
    }

    @Test fun `nothing played yet plays the list from the tapped song`() {
        val q = queueWithHistory(played = emptyList(), context = listOf("w", "x"), start = 1)
        assertEquals(listOf("x"), q.items)
        assertEquals(0, q.startIndex)
    }

    @Test fun `tapping the song that is playing doesn't put it in the past twice`() {
        val q = queueWithHistory(played = listOf("a", "x"), context = listOf("x", "y"), start = 0)
        assertEquals(listOf("a", "x", "y"), q.items)
        assertEquals(1, q.startIndex)
    }

    @Test fun `the past keeps only the newest songs`() {
        val played = (1..80).map { "p$it" }
        val q = queueWithHistory(played, context = listOf("x"), start = 0)
        assertEquals(MAX_HISTORY, q.startIndex)
        assertEquals("p31", q.items.first())
        assertEquals("p80", q.items[MAX_HISTORY - 1])
    }

    @Test fun `a start outside the list is clamped`() {
        val q = queueWithHistory(played = listOf("a"), context = listOf("x", "y"), start = 9)
        assertEquals(listOf("a", "y"), q.items)
        assertEquals(1, q.startIndex)
    }
}
