package com.mero.data

import android.app.DownloadManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseHighlightsTest {
    @Test
    fun `each bullet becomes one plain line, its bold lead`() {
        val notes = "**Mero 1.17.4: songs play.**\n\n## What changed\n\n" +
            "- **Fixed: songs that failed to load, or stopped at the same spot\n  every time.** Mero now throws away the damaged piece and\n  carries on.\n" +
            "- **A simpler search box**, and more like it.\n"
        assertEquals(listOf("Fixed: songs that failed to load, or stopped at the same spot every time", "A simpler search box"), releaseHighlights(notes))
    }

    @Test
    fun `a bullet without a bold lead is shown whole, without its markup`() =
        assertEquals(listOf("Lyrics open faster, see the guide"), releaseHighlights("* Lyrics open `faster`, see [the guide](https://x.y)\n"))

    @Test
    fun `text after the list is not part of the last bullet`() =
        assertEquals(listOf("One"), releaseHighlights("- One\n\nInstall as usual.\n"))

    @Test
    fun `notes with no list fall back to the headline, and no notes to nothing`() {
        assertEquals(listOf("Small fixes."), releaseHighlights("**Small fixes.**"))
        assertEquals(emptyList<String>(), releaseHighlights(" \n"))
    }

    @Test
    fun `a failed download says why`() {
        assertEquals("There isn't enough space on this phone.", downloadProblem(DownloadManager.ERROR_INSUFFICIENT_SPACE))
        assertEquals("The connection dropped.", downloadProblem(DownloadManager.ERROR_HTTP_DATA_ERROR))
        assertEquals("The connection dropped.", downloadProblem(DownloadManager.ERROR_CANNOT_RESUME))
        assertEquals("The download didn't finish.", downloadProblem(404))
    }

    @Test
    fun `an update that failed to download is still the update on offer`() {
        val r = Release("2.0", "", "", 0)
        assertEquals(r, UpdateState.Failed("x", r).release())
        assertNull(UpdateState.Failed("x").release())
        assertNull(UpdateState.Checking.release())
    }
}
