package com.mero.data.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same rules as the Windows app (core/src/social/live.rs). */
class SaidTest {
    private fun said(video: String, pos: Long, playing: Boolean, at: Long, speed: Float = 1f, dur: Long = 200_000) =
        Said(video, "T", "A", null, dur, pos, playing, speed, at)

    private val last = said("v1", 10_000, true, 0)

    @Test fun `a song that just plays on is not news`() = assertFalse(isNews(last, said("v1", 15_000, true, 5_000)))

    @Test fun `a jump, a stall, a pause, another song, another speed and nothing at all are news`() {
        assertTrue(isNews(last, said("v1", 60_000, true, 5_000)))
        assertTrue(isNews(last, said("v1", 10_000, true, 5_000)))
        assertTrue("a second to start", isNews(last, said("v1", 14_000, true, 5_000)))
        assertTrue(isNews(last, said("v1", 15_000, false, 5_000)))
        assertTrue(isNews(last, said("v2", 0, true, 5_000)))
        assertTrue(isNews(last, said("v1", 15_000, true, 5_000, speed = 2f)))
        assertTrue(isNews(last, null))
        assertTrue(isNews(null, last))
        assertFalse(isNews(null, null))
    }

    @Test fun `a length that became known is news`() = assertTrue(isNews(said("v1", 0, true, 0, dur = 0), said("v1", 500, true, 500)))

    @Test fun `a paused song stays where it is`() = assertFalse(isNews(said("v1", 10_000, false, 0), said("v1", 10_000, false, 90_000)))

    @Test fun `twice the speed goes twice as far`() =
        assertFalse(isNews(said("v1", 10_000, true, 0, speed = 2f), said("v1", 20_000, true, 5_000, speed = 2f)))
}
