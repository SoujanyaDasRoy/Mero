package com.mero.data.friends

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same cases as the Windows app's ListenAlongTests, so both behave alike. */
class ListenAlongTest {
    private fun p(video: String = "dQw4w9WgXcQ", pos: Long = 10_000, playing: Boolean = true, at: Long = 1_000_000, dur: Long = 200_000) =
        Presence(video, "Title", "Artist", null, dur, pos, playing, at)

    private fun me(id: String? = "dQw4w9WgXcQ", pos: Long = 10_000, playing: Boolean = true) = MyPlayback(id, pos, playing)

    @Test fun aDifferentSongIsPlayedAtTheHostsSpot() =
        assertEquals(ListenStep(ListenAction.Play, "dQw4w9WgXcQ", 14_000, true), ListenAlong.next(p(), 1_004_000, me("other")))

    @Test fun nothingPlayingStartsTheHostsSong() = assertEquals(ListenAction.Play, ListenAlong.next(p(), 1_000_000, me(null, 0, false)).action)

    @Test fun inStepDoesNothing() = assertEquals(ListenAction.None, ListenAlong.next(p(), 1_002_000, me(pos = 12_500)).action)

    @Test fun driftSeeks() = assertEquals(ListenStep(ListenAction.Seek, "dQw4w9WgXcQ", 15_000, true), ListenAlong.next(p(), 1_005_000, me(pos = 9_000)))

    @Test fun hostPausedPauses() =
        assertEquals(ListenStep(ListenAction.Pause, "dQw4w9WgXcQ", 10_000, false), ListenAlong.next(p(playing = false), 1_060_000, me(pos = 10_200)))

    @Test fun hostResumedResumes() = assertEquals(ListenAction.Resume, ListenAlong.next(p(), 1_000_500, me(playing = false)).action)

    @Test fun neverPastTheEnd() = assertEquals(199_000L, ListenAlong.next(p(pos = 190_000), 1_020_000, me("x")).positionMs)

    @Test fun silentHostIsGone() = assertEquals(ListenAction.HostGone, ListenAlong.next(p(at = 0), ListenAlong.STALE_AFTER_MS + 1, me()).action)

    @Test fun noPresenceWaits() = assertEquals(ListenAction.None, ListenAlong.next(null, 5, me()).action)

    @Test fun presenceIsSentOnChangeAndOnAHeartbeat() {
        val sent = Sent("a", 5_000, true, 0)
        assertTrue(PresenceReporter.shouldSend(null, "a", 0, true, 0, 0))
        assertTrue(PresenceReporter.shouldSend(sent, "b", 0, true, 1_000, 0))
        assertTrue(PresenceReporter.shouldSend(sent, "a", 6_000, false, 1_000, 0))
        assertTrue(PresenceReporter.shouldSend(sent, "a", 60_000, true, 2_000, 0))
        assertFalse(PresenceReporter.shouldSend(sent, "a", 15_000, true, 10_000, 0))
        assertTrue(PresenceReporter.shouldSend(sent, "a", 65_000, true, 60_000, 0))
        assertTrue(PresenceReporter.shouldSend(sent, "a", 15_000, true, 10_000, 1))
        assertFalse(PresenceReporter.shouldSend(Sent("a", 5_000, false, 0), "a", 5_000, false, 120_000, 0))
    }
}
