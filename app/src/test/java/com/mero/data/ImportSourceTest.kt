package com.mero.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportSourceTest {
    @Test
    fun `the link says which service it is from`() {
        val spotify = ImportSource.SPOTIFY
        val youtube = ImportSource.YOUTUBE
        assertEquals(spotify, importSourceOf("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc"))
        assertEquals(spotify, importSourceOf("  https://open.spotify.com/intl-hi/playlist/37i9dQZF1DXcBWIGoYBM5M "))
        assertEquals(spotify, importSourceOf("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals(youtube, importSourceOf("https://music.youtube.com/playlist?list=PL6Lt9p1lIRZ311J9ZHuzkR5A3xesae2pk&si=x"))
        assertEquals(youtube, importSourceOf("https://www.youtube.com/playlist?list=PLMC9KNkIncKvYin_USF1qoJQnIyMAfRxl"))
        assertEquals(youtube, importSourceOf("https://www.youtube.com/watch?v=kXYiU_JCYtU&list=PL6Lt9p1lIRZ311J9ZHuzkR5A3xesae2pk"))
        assertEquals(youtube, importSourceOf("PL6Lt9p1lIRZ311J9ZHuzkR5A3xesae2pk"))
    }

    @Test
    fun `anything else is not a link to import`() {
        assertNull(importSourceOf(""))
        assertNull(importSourceOf("   "))
        assertNull(importSourceOf("my favourite songs"))
        assertNull(importSourceOf("https://example.com/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(importSourceOf("https://www.youtube.com/watch?v=kXYiU_JCYtU")) // a song, not a playlist
    }
}
