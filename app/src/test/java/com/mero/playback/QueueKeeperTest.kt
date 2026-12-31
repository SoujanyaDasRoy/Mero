package com.mero.playback

import com.mero.data.PlayRow
import com.mero.domain.Origin
import com.mero.domain.Origin.AUTO_QUEUE
import com.mero.domain.Origin.LISTEN_ALONG
import com.mero.domain.Origin.MIX
import com.mero.domain.Origin.USER_CHOSE
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueKeeperTest {
    private fun on(id: String, origin: Origin = USER_CHOSE, artist: String = "artist of $id") = Listed(id, artist, origin)
    private fun list(range: IntRange, origin: Origin = USER_CHOSE) = range.map { on("s$it", origin) }

    /** The last hour, newest first: heard whole unless told otherwise. */
    private fun play(id: String, origin: Origin = USER_CHOSE, listened: Long = 200_000, artist: String = "artist of $id") =
        PlayRow(id, artist, 0, listened, 200_000, origin.name, false)
    private fun ids(m: SessionMood) = m.anchors.map { it.second }

    @Test fun `fills to fifteen once fewer than five are left`() {
        assertEquals(15, needed(0))
        assertEquals(11, needed(4))
        assertEquals(0, needed(5))
        assertEquals(0, needed(40))
    }

    @Test fun `a song added by hand goes after the other picks and before suggestions`() {
        assertEquals(0, ownSpot(emptyList()))
        assertEquals(0, ownSpot(listOf(AUTO_QUEUE, AUTO_QUEUE)))
        assertEquals(2, ownSpot(listOf(USER_CHOSE, USER_CHOSE, AUTO_QUEUE)))
        assertEquals(2, ownSpot(listOf(MIX, USER_CHOSE, MIX)))
        assertEquals("behind a friend's songs too", 1, ownSpot(listOf(LISTEN_ALONG, AUTO_QUEUE)))
    }

    @Test fun `a list is followed as a whole, five songs spread over it`() =
        assertEquals(listOf("s0", "s2", "s5", "s7", "s9"), ids(moodOf(list(0..9), at = 9, hour = emptyList())))

    @Test fun `songs skipped in the list are not followed`() {
        val m = moodOf(list(0..4), at = 4, hour = listOf(play("s4", listened = 5_000), play("s0", listened = 5_000)))
        assertEquals(listOf("s3", "s2", "s1"), ids(m))
    }

    @Test fun `one tapped song leads, then the picks before it, then suggestions heard to the end`() {
        val timeline = listOf(on("old"), on("x", AUTO_QUEUE), on("now"))
        val hour = listOf(play("now", listened = 0), play("x", AUTO_QUEUE), play("half", AUTO_QUEUE, 100_000), play("old"))
        assertEquals(listOf(1.0 to "now", 0.5 to "old", 0.3 to "x"), moodOf(timeline, 2, hour).anchors)
    }

    @Test fun `when the newest pick is left early, what plays now leads and not the mood before it`() {
        val timeline = listOf(on("pick"), on("now", AUTO_QUEUE))
        val hour = listOf(play("pick", listened = 12_000), play("old"))
        assertEquals(listOf(1.0 to "now", 0.5 to "old"), moodOf(timeline, 1, hour).anchors)
    }

    @Test fun `with nothing picked the song playing leads`() =
        assertEquals(listOf(1.0 to "m1"), moodOf(listOf(on("m0", MIX), on("m1", MIX)), 1, emptyList()).anchors)

    @Test fun `two early skips turn an artist down for now, unless the person picked them`() {
        val hour = listOf(play("a", AUTO_QUEUE, 5_000, "loud"), play("b", AUTO_QUEUE, 5_000, "loud"), play("c", AUTO_QUEUE, 5_000, "once"))
        assertEquals(setOf("loud"), moodOf(listOf(on("now")), 0, hour).turnedDown)
        assertEquals(emptySet<String>(), moodOf(listOf(on("now", artist = "loud")), 0, hour).turnedDown)
    }

    @Test fun `planning again leaves picks, friends' songs and the very next one alone`() {
        val ahead = listOf(on("next", AUTO_QUEUE), on("mine"), on("friend", LISTEN_ALONG), on("a", AUTO_QUEUE), on("m", MIX), on("loud", MIX, "loud"), on("b", AUTO_QUEUE))
        assertEquals(listOf(3, 5, 6), replaceable(ahead, setOf("loud"), emptySet()))
        assertEquals("a hidden song goes even when it is next", listOf(0, 3, 6), replaceable(ahead, emptySet(), setOf("next", "mine")))
    }
}
