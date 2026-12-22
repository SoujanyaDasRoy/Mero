package com.mero.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Real pages of a 555-song playlist, trimmed (docs/import-vectors): the Windows tests read the same two files. */
class PlaylistPagesTest {
    private fun page(name: String) = Json.parseToJsonElement(File("../docs/import-vectors/$name").readText())

    @Test
    fun `a long playlist's first page gives its songs and where the rest is`() {
        val chunk = parsePlaylistChunk(page("playlist-first.json"))
        assertEquals("Alternative rock of the 2000s (2000-2009)", chunk.title)
        assertEquals(
            listOf(
                Triple("kXYiU_JCYtU", "Numb", "Linkin Park"),
                Triple("eVTXPUF4Oz4", "In the End", "Linkin Park"),
                Triple("3YxaaGgTQYM", "Bring Me To Life", "Evanescence"),
            ),
            chunk.songs.map { Triple(it.id, it.title, it.artist) },
        )
        assertEquals(188, chunk.songs.first().durationSec)
        // the shelf's own token, not the page's (that one loads "related" shelves)
        assertTrue(chunk.next!!.startsWith("4qmFsgKHARIkVkxQTDZM"))
    }

    @Test
    fun `a later page gives more songs and the next token, and the last page gives none`() {
        val chunk = parsePlaylistChunk(page("playlist-next.json"))
        assertEquals(listOf("8295rOMvtQI", "8k6C_3Q4S1o"), chunk.songs.map { it.id })
        assertTrue(chunk.next!!.startsWith("4qmFsgKFARIkVkxQTDZM"))

        val last = parsePlaylistChunk(Json.parseToJsonElement("""{"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[]}}]}"""))
        assertTrue(last.songs.isEmpty())
        assertNull(last.next)
    }
}
