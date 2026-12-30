package com.mero.data

import com.mero.domain.Song

/** The order a list of songs is shown and played in. Only how it is shown: what is stored keeps its own order. */
enum class SongOrder(val label: String, val detail: String? = null) {
    NewestFirst("Last added", "New songs go to the top"),
    OldestFirst("First added", "New songs go to the bottom"),
    Alphabetical("A\u2013Z"),
    MostPlayed("Most played"),

    /** A smart playlist's own: its rule decides. */
    Rule("Smart order");

    companion object {
        /** What a playlist, liked songs or downloads can be sorted by. */
        val added = listOf(NewestFirst, OldestFirst, Alphabetical, MostPlayed)

        /** A smart playlist fills itself, so nothing in it was ever "added". */
        val smart = listOf(Rule, Alphabetical, MostPlayed)

        fun of(saved: String, fallback: SongOrder): SongOrder = entries.firstOrNull { it.name == saved } ?: fallback
    }
}

/** A list kept in [storedAs] order, shown in [want] order. [plays]: song id to times played. Ties keep the stored order. */
fun List<Song>.inOrder(want: SongOrder, storedAs: SongOrder, plays: Map<String, Int>): List<Song> = when (want) {
    storedAs, SongOrder.Rule -> this
    SongOrder.Alphabetical -> sortedBy { it.title.lowercase() }
    SongOrder.MostPlayed -> sortedByDescending { plays[it.id] ?: 0 }
    SongOrder.NewestFirst, SongOrder.OldestFirst -> asReversed()
}
