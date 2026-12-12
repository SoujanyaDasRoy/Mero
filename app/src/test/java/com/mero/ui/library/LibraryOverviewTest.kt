package com.mero.ui.library

import com.mero.data.db.PlaylistSummary
import com.mero.data.db.SmartPlaylistSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryOverviewTest {
    private val road = PlaylistSummary("p1", "Road trip", createdAt = 3, trackCount = 10, artworkUrl = null)
    private val gym = PlaylistSummary("p2", "gym", createdAt = 5, trackCount = 2, artworkUrl = null)
    private val most = SmartPlaylistSummary("s1", "Best of", "most", 0, "", trackCount = 25)

    private fun names(list: List<Any>) = list.map { if (it is PlaylistSummary) it.name else (it as SmartPlaylistSummary).name }

    @Test fun recentIsNewestFirstThenSmart() =
        assertEquals(listOf("gym", "Road trip", "Best of"), names(orderPlaylists(listOf(road, gym), listOf(most), PlaylistSort.Recent, "")))

    @Test fun nameIgnoresCase() =
        assertEquals(listOf("Best of", "gym", "Road trip"), names(orderPlaylists(listOf(road, gym), listOf(most), PlaylistSort.Name, "")))

    @Test fun sizeIsBiggestFirst() =
        assertEquals(listOf("Best of", "Road trip", "gym"), names(orderPlaylists(listOf(road, gym), listOf(most), PlaylistSort.Size, "")))

    @Test fun searchFiltersBothKinds() {
        assertEquals(listOf("Road trip"), names(orderPlaylists(listOf(road, gym), listOf(most), PlaylistSort.Recent, " ROAD ")))
        assertEquals(listOf("Best of"), names(orderPlaylists(listOf(road, gym), listOf(most), PlaylistSort.Recent, "best")))
    }
}
