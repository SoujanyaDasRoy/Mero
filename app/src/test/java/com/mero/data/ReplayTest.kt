package com.mero.data

import com.mero.domain.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayTest {
    private val day = 86_400_000L
    private fun song(id: String) = Song(id, id, "artist")
    private fun play(id: String, at: Long, origin: String = "USER_CHOSE", listened: Long = 200_000) = PlayRow(id, "artist", at, listened, 200_000, origin, false)

    @Test fun `counts chosen songs that morning's ranking had, and suggestions left early`() = runBlocking {
        val log = listOf(play("x", 100 * day + 1), play("y", 101 * day + 1), play("cut", 101 * day + 2, listened = 50_000), play("s", 101 * day + 3, "AUTO_QUEUE", 5_000), play("t", 101 * day + 4, "MIX"))
        val seen = ArrayList<Taste>()
        val score = replay(log, listOf(song("late") to 101 * day + 5), log.associate { it.trackId to song(it.trackId) }, emptyList(), emptyList(), days = 3) { taste, _ ->
            seen += taste
            listOf(song("x"))
        }
        assertEquals(Score(hits = 1, chosen = 2, suggested = 2, skipped = 1), score)
        assertTrue("nothing of the day itself is known that morning", seen[0].log.isEmpty() && seen[1].log.single().trackId == "x")
        assertTrue(seen.all { it.likedIds.isEmpty() })
    }

    @Test fun `no history, no score`() = runBlocking { assertEquals(Score(0, 0, 0, 0), replay(emptyList(), emptyList(), emptyMap(), emptyList(), emptyList()) { _, _ -> emptyList() }) }
}
