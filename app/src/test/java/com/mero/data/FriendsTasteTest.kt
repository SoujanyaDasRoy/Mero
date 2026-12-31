package com.mero.data

import com.mero.domain.Song
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FriendsTasteTest {
    private val now = 400L * 86_400_000
    private fun play(id: String, minutesAgo: Long, listened: Long = 200_000, origin: String = "USER_CHOSE") =
        PlayRow(id, "a", now - minutesAgo * 60_000, listened, 200_000, origin, false)

    @Test fun `what is sent is song ids and weights, nothing hidden, skipped, heard along or only on this phone`() {
        val log = listOf(
            play("aaaaaaaaaaa", 60), play("aaaaaaaaaaa", 50), play("bbbbbbbbbbb", 46), play("content://file", 40),
            play("hiddenhidde", 30), play("skippedskip", 25, listened = 3_000, origin = "AUTO_QUEUE"), play("friendsfrie", 20, origin = "LISTEN_ALONG"),
        )
        val s = summaryOf(Taste(log = log, nope = setOf("hiddenhidde")), now)
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), s.songs.keys.toList())
        assertEquals(1.0, s.songs.getValue("aaaaaaaaaaa"), 1e-6)
        assertEquals(0.5, s.songs.getValue("bbbbbbbbbbb"), 1e-3)
        assertEquals(listOf("aaaaaaaaaaa" to "bbbbbbbbbbb"), s.pairs.map { it.first to it.second })
    }

    @Test fun `reads back what it writes, and nothing from nonsense`() {
        val t = FriendsTaste(mapOf("aaaaaaaaaaa" to 0.5), listOf(Triple("aaaaaaaaaaa", "bbbbbbbbbbb", 0.25)), mapOf("aaaaaaaaaaa" to Song("aaaaaaaaaaa", "T", "A", durationSec = 9)))
        assertEquals(t, FriendsTaste.parse(t.toJson().toString()))
        assertEquals(FriendsTaste(), FriendsTaste.parse("{\"songs\":3"))
    }
}
