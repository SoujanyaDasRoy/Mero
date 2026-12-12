package com.mero.data

import org.junit.Assert.assertEquals
import org.junit.Test

class CaptionsTest {
    @Test fun songIsBoldTitleArtistBlankLineThenLink() = assertEquals(
        "*Kesariya*\nArijit Singh\n\nListen on Mero\nhttps://meroapp.pages.dev/s/abc",
        Captions.song("Kesariya", "Arijit Singh", "https://meroapp.pages.dev/s/abc"),
    )

    @Test fun asterisksInANameDoNotBreakTheBold() =
        assertEquals("*Hello World*", Captions.song("Hello *World*", "", "x").lineSequence().first())

    @Test fun aSongWithNoArtistHasNoEmptyLine() =
        assertEquals("*Song*\n\nListen on Mero\nx", Captions.song("Song", "  ", "x"))

    @Test fun playlistCountsSongs() {
        assertEquals("*Road trip*\nPlaylist · 42 songs\n\nOpen in Mero\nl", Captions.playlist("Road trip", 42, "l"))
        assertEquals("Playlist · 1 song", Captions.playlist("One", 1, "l").lines()[1])
    }

    @Test fun groupSaysJoin() =
        assertEquals("*Hostel*\nGroup playlist · add songs together\n\nJoin on Mero\nl", Captions.group("Hostel", "l"))
}
