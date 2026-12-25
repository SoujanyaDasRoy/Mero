package com.mero.data.friends

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Listening along against a small pretend share site: whose song wins when the follower picks their own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FollowTest {
    @Volatile private var following = true
    @Volatile private var slowMs = 0L
    @Volatile private var hostSong = "hosthosthos"
    private val refuse = AtomicInteger(0)
    private val site = ServerSocket(0)

    init {
        thread(isDaemon = true) {
            while (!site.isClosed) {
                val socket = runCatching { site.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    socket.use {
                        val asked = it.getInputStream().bufferedReader().readLine() ?: return@use
                        Thread.sleep(if (asked.startsWith("DELETE")) slowMs * 2 else slowMs) // a check already on its way is answered first
                        val (code, body) = answer(asked)
                        it.getOutputStream().write("HTTP/1.1 $code X\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                    }
                }
            }
        }
    }

    private fun answer(asked: String): Pair<Int, String> {
        val now = System.currentTimeMillis()
        val host = """{"video":"$hostSong","title":"T","artist":"A","thumb":null,"dur":200000,"pos":1000,"playing":true,"at":$now}"""
        return when {
            asked.startsWith("DELETE") -> if (refuse.getAndDecrement() > 0) 500 to "{}" else { following = false; 200 to "{}" }
            asked.startsWith("POST") -> { following = true; 200 to """{"state":"on"}""" }
            "/api/listen/" in asked -> if (following) 200 to """{"state":"on","now":$now,"presence":$host}""" else 404 to """{"error":"ended"}"""
            else -> 200 to """{"now":$now,"me":{"code":"abcdefgh","name":null,"username":null,"share":true},"friends":[],
                "following":${if (following) """{"id":7,"name":"Host","username":null,"state":"on"}""" else "null"}}""".replace("\n", "")
        }
    }

    private class Player : FollowPlayer {
        val songs = mutableListOf<String>()
        val seeks = mutableListOf<String>()
        override val now get() = MyPlayback(songs.lastOrNull(), 1_000, true)
        override fun play(host: Presence, hostName: String) { songs += host.video }
        override fun seekTo(ms: Long) { seeks += songs.last() }
        override fun pause() = Unit
        override fun resume() = Unit
    }

    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1) + Job())
    private val friends = FriendsController(FriendsApi("http://127.0.0.1:${site.localPort}")) { "token" }
    private val player = Player()

    @After fun close() { scope.cancel(); site.close() }

    /** What the app does: follows while the overview says so, and tells the controller when the song here changes. */
    private suspend fun app() {
        friends.refresh()
        scope.launch {
            var loop: Job? = null
            friends.overview.collect { o ->
                loop?.cancel()
                loop = o?.following?.let { f -> scope.launch { friends.follow(f.host, player, everyMs = 40, loadingMs = 20) } }
            }
        }
        scope.launch { while (true) { friends.refresh(); delay(150) } }
        scope.launch {
            var last: String? = null
            var told: Job? = null
            while (true) {
                val song = player.now.songId
                if (song != last) { last = song; told?.cancel(); told = scope.launch { friends.songChanged(song) } }
                delay(5)
            }
        }
        wait { player.songs.lastOrNull() == hostSong }
    }

    private suspend fun wait(until: () -> Boolean) = repeat(300) { if (until()) return; delay(10) }

    private fun pick(slow: Long, refused: Int) = runBlocking {
        app()
        delay(100)
        slowMs = slow
        refuse.set(refused)
        delay(slow * 2)
        val before = player.songs.size
        player.songs += "mymymymymym"
        delay(900)
        assertEquals("only my song after I picked it", listOf("mymymymymym"), player.songs.drop(before))
        wait { !following }
        assertFalse("the site hears I left", following)
    }

    @Test fun mySongStays() = pick(slow = 0, refused = 0)

    @Test fun mySongStaysOnSlowInternet() = pick(slow = 120, refused = 0)

    @Test fun mySongStaysWhenTheSiteRefusesToEndIt() = pick(slow = 0, refused = 3)

    @Test fun theHostsNextSongStartsHere() = runBlocking {
        app()
        delay(150)
        hostSong = "nextnextnex"
        wait { player.songs.last() == "nextnextnex" }
        delay(300)
        assertEquals("nextnextnex", player.songs.last())
        assertEquals("still following", 7L, friends.overview.value?.following?.host?.id)
    }
}
