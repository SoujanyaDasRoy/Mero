package com.mero.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TileArtTest {
    private val info = TileInfo(10, listOf("a", "b", "c"), listOf("arijit singh"))

    @Test fun cacheRoundTripsAndSkipsBrokenLines() {
        val tiles = mapOf("Lo-Fi" to info, "pod:News" to TileInfo(11, emptyList(), emptyList()))
        assertEquals(tiles, TileCache.parse(TileCache.encode(tiles) + "\nbroken\tline"))
    }

    @Test fun coverRotatesByDayAndEmptyHasNone() {
        assertNotEquals(info.artFor(1), info.artFor(2))
        assertEquals(info.artFor(1), info.artFor(4))
        assertNull(TileInfo(0, emptyList(), emptyList()).artFor(5))
    }

    @Test fun staleAfterAWeek() {
        assertEquals(false, info.isStale(16))
        assertEquals(true, info.isStale(17))
    }

    @Test fun listenersArtistsComeFirstAndNothingIsLost() {
        val keys = listOf("A", "B", "C", "D")
        val tiles = mapOf("C" to info)
        val ordered = orderTiles(keys, tiles, mapOf("arijit singh" to 3), day = 100)
        assertEquals("C", ordered.first())
        assertEquals(keys.toSet(), ordered.toSet())
        assertEquals(4, ordered.size)
    }

    @Test fun theRestChangesFromDayToDay() {
        val keys = (1..12).map { "g$it" }
        val days = (1L..7L).map { orderTiles(keys, emptyMap(), emptyMap(), it) }.toSet()
        assertEquals(true, days.size >= 5)
    }
}
