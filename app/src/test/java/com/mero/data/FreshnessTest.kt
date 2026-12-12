package com.mero.data

import com.mero.domain.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreshnessTest {
    private fun song(id: String, artist: String = "A$id") = Song(id = id, title = "T$id", artist = artist, durationSec = 200, thumbnailUrl = null)
    private val pool = (1..30).map { song("s$it", "artist${it % 10}") }

    @Test fun dailyPickIsStableWithinADay() =
        assertEquals(dailyPick(pool, 20_000, 1, 5) { 1.0 }, dailyPick(pool, 20_000, 1, 5) { 1.0 })

    @Test fun dailyPickChangesFromDayToDay() {
        val days = (20_000L..20_006L).map { dailyPick(pool, it, 1, 5) { 1.0 }.map { s -> s.id } }
        assertTrue("a week of picks should not all be the same", days.toSet().size >= 5)
    }

    @Test fun differentSlotsOnTheSameDayDiffer() =
        assertNotEquals(dailyPick(pool, 20_000, 1, 5) { 1.0 }, dailyPick(pool, 20_000, 2, 5) { 1.0 })

    @Test fun dailyPickNeverRepeatsAndCapsAtTheListSize() {
        val picked = dailyPick(pool.take(4), 1, 0, 10) { 1.0 }
        assertEquals(4, picked.size)
        assertEquals(4, picked.toSet().size)
    }

    @Test fun heavierItemsArePickedMoreOftenButNotAlways() {
        val heavy = song("heavy")
        val list = listOf(heavy) + pool
        val hits = (0L until 200L).count { day -> heavy in dailyPick(list, day, 0, 3) { if (it == heavy) 20.0 else 1.0 } }
        assertTrue("heavy picked on most days ($hits/200)", hits > 120)
        assertTrue("but not every day ($hits/200)", hits < 200)
    }

    @Test fun zeroWeightIsNeverPicked() =
        assertTrue(dailyPick(pool, 5, 0, 29) { if (it.id == "s1") 0.0 else 1.0 }.none { it.id == "s1" })

    @Test fun servedPenaltyFadesOverAWeek() {
        assertEquals(0.0, servedPenalty(null), 0.0)
        assertTrue(servedPenalty(0) > servedPenalty(3))
        assertTrue(servedPenalty(3) > 0.0)
        assertEquals(0.0, servedPenalty(7), 0.0)
        assertEquals(0.0, servedPenalty(30), 0.0)
    }

    @Test fun servedMemoryRoundTripsAndForgetsAfterTwoWeeks() {
        val text = Served.add("", listOf("a", "b"), day = 100)
        val again = Served.add(text, listOf("b", "c"), day = 110)
        val map = Served.parse(again)
        assertEquals(mapOf("a" to 100L, "b" to 110L, "c" to 110L), map)
        assertEquals(setOf("b", "c"), Served.parse(Served.add(again, emptyList(), day = 115)).keys)
        assertEquals(emptyMap<String, Long>(), Served.parse("garbage,,:x"))
    }

    @Test fun mixSeedsRotateArtistsAndSongsAcrossDaysButStayWithTheListenersArtists() {
        val ranked = (1..40).map { song("r$it", "artist${it % 8}") }
        val a = mixSeedsForDay(ranked, day = 20_000)
        val b = mixSeedsForDay(ranked, day = 20_001)
        assertEquals(4, a.size)
        assertTrue((a + b).all { m -> ranked.any { it.id == m.seed.id } })
        val week = (20_000L..20_006L).map { d -> mixSeedsForDay(ranked, d).map { it.seed.id } }
        assertTrue("seeds change over a week", week.toSet().size >= 5)
        assertEquals(4, a.map { it.artist }.toSet().size)
    }

    @Test fun mixSeedsPreferSongsWithACover() {
        val bare = (1..6).map { song("b$it", "solo") }
        val covered = song("c1", "solo").copy(thumbnailUrl = "https://x/c1.jpg")
        assertEquals("c1", mixSeedsForDay(bare + covered, day = 9, count = 1).single().seed.id)
    }

    @Test fun discoverKeepsOnlyUnplayedAndCapsKnownArtists() {
        val known = setOf("artist1")
        val candidates = (1..12).map { song("d$it", if (it <= 8) "Artist1" else "New$it") }
        val out = discoverFilter(candidates, playedIds = setOf("d9"), knownArtists = known, limit = 9)
        assertTrue(out.none { it.id == "d9" })
        val knownShare = out.count { primaryArtist(it) in known }
        assertTrue("known artists at most a third: $knownShare of ${out.size}", knownShare * 3 <= out.size)
        assertEquals(listOf("d1", "d10", "d11", "d12"), out.map { it.id })
    }

    @Test fun rediscoverIsLovedSongsNotHeardForAMonth() {
        val now = 100L * 86_400_000L
        val day = 86_400_000L
        val stats = listOf(
            SongStats(song("old-liked"), liked = true, plays = 1, lastPlayedAt = now - 40 * day, skips = 0),
            SongStats(song("old-played"), liked = false, plays = 5, lastPlayedAt = now - 31 * day, skips = 0),
            SongStats(song("recent"), liked = true, plays = 9, lastPlayedAt = now - 2 * day, skips = 0),
            SongStats(song("barely"), liked = false, plays = 2, lastPlayedAt = now - 60 * day, skips = 0),
            SongStats(song("skipped"), liked = false, plays = 6, lastPlayedAt = now - 60 * day, skips = 5),
        )
        assertEquals(setOf("old-liked", "old-played"), rediscover(stats, now, day = 100).map { it.id }.toSet())
    }
}
