package com.mero.data

import com.mero.domain.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class SongOrderTest {
    private fun songs(vararg titles: String) = titles.map { Song(id = it, title = it, artist = "") }
    private fun List<Song>.shown(want: SongOrder, storedAs: SongOrder, plays: Map<String, Int> = emptyMap()) =
        inOrder(want, storedAs, plays).map { it.id }

    @Test
    fun `a playlist is stored oldest first, so last added puts a new song at the top`() {
        val stored = songs("old", "middle", "new")
        assertEquals(listOf("old", "middle", "new"), stored.shown(SongOrder.OldestFirst, SongOrder.OldestFirst))
        assertEquals(listOf("new", "middle", "old"), stored.shown(SongOrder.NewestFirst, SongOrder.OldestFirst))
    }

    @Test
    fun `liked songs are stored newest first, so first added puts a new song at the bottom`() {
        assertEquals(listOf("old", "new"), songs("new", "old").shown(SongOrder.OldestFirst, SongOrder.NewestFirst))
        assertEquals(listOf("new", "old"), songs("new", "old").shown(SongOrder.NewestFirst, SongOrder.NewestFirst))
    }

    @Test
    fun `A to Z ignores capitals`() {
        assertEquals(listOf("apna", "Bekhayali", "chaleya"), songs("chaleya", "Bekhayali", "apna").shown(SongOrder.Alphabetical, SongOrder.OldestFirst))
    }

    @Test
    fun `most played comes first, and songs played equally keep their order`() {
        val plays = mapOf("c" to 9, "b" to 2)
        assertEquals(listOf("c", "b", "a", "d"), songs("a", "b", "c", "d").shown(SongOrder.MostPlayed, SongOrder.OldestFirst, plays))
    }

    @Test
    fun `a smart playlist keeps its rule's order until another is chosen`() {
        assertEquals(listOf("b", "a"), songs("b", "a").shown(SongOrder.Rule, SongOrder.Rule))
        assertEquals(listOf("a", "b"), songs("b", "a").shown(SongOrder.Alphabetical, SongOrder.Rule))
    }

    @Test
    fun `an unknown or missing saved choice falls back to the list's own order`() {
        assertEquals(SongOrder.NewestFirst, SongOrder.of("NewestFirst", SongOrder.OldestFirst))
        assertEquals(SongOrder.OldestFirst, SongOrder.of("", SongOrder.OldestFirst))
        assertEquals(SongOrder.NewestFirst, SongOrder.of("Sideways", SongOrder.NewestFirst))
    }
}
