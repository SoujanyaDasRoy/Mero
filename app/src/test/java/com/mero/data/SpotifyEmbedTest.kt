package com.mero.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** The shared Spotify embed page (docs/import-vectors): the same file the Windows tests read. */
class SpotifyEmbedTest {
    @Test
    fun `the embed page gives the name and each songs first artist`() {
        val page = File("../docs/import-vectors/spotify-embed.html").readText()
        val (name, tracks) = parseSpotifyEmbed(page)!!
        assertEquals("Today’s Top Hits", name)
        assertEquals(
            listOf("Stop The Wedding!" to "Ashe", "Housewife" to "Tate McRae", "BbY WOW" to "KAROL G", "No Artist" to ""),
            tracks.map { it.title to it.artist },
        )
        assertNull(parseSpotifyEmbed("<html>nothing here</html>"))
        assertNull(parseSpotifyEmbed("""<script id="__NEXT_DATA__" type="application/json">{"props":{}}</script>"""))
    }
}
