package com.mero.playback

import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The songs still to come on a real player, with shuffle on and off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpcomingTest {
    private val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()

    private fun item(id: String) = MediaItem.Builder().setMediaId(id).setUri("mero://$id").build()
    private fun next() = player.comingUp().map { player.getMediaItemAt(it).mediaId }

    @After fun close() = player.release()

    @Test fun inOrder() {
        player.setMediaItems(listOf("a", "b", "c", "d").map(::item), 1, 0)
        assertEquals(listOf("c", "d"), next())
        player.addUpcoming(item("x"), 0)
        player.addUpcoming(item("y"), 1)
        assertEquals(listOf("x", "y", "c", "d"), next())
        player.moveUpcoming(player.comingUp()[3], 0)
        assertEquals(listOf("d", "x", "y", "c"), next())
        player.moveUpcoming(player.comingUp()[0], 9)
        assertEquals(listOf("x", "y", "c", "d"), next())
        assertEquals("b", player.currentMediaItem?.mediaId)
    }

    @Test fun shuffled() {
        player.setMediaItems(('a'..'h').map { item(it.toString()) }, 3, 0)
        player.shuffleModeEnabled = true
        val before = next()
        player.addUpcoming(item("x"), 0)
        assertEquals(listOf("x") + before, next())
        player.moveUpcoming(player.comingUp().last(), 1)
        assertEquals((listOf("x") + before).let { listOf(it[0], it.last()) + it.subList(1, it.size - 1) }.distinct(), next())
        assertEquals("d", player.currentMediaItem?.mediaId)
    }
}
