package com.mero.data

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamRepositoryTest {
    private val started = CopyOnWriteArrayList<String>()
    private val stopped = CopyOnWriteArrayList<String>()

    /** Ids starting with "slow" never come; the rest do at once. */
    private val api = PlayerApi { id ->
        started += id
        if (id.startsWith("slow")) try { CompletableDeferred<Unit>().await() } finally { stopped += id }
        listOf(AudioFormat(itag = 251, url = "https://x/$id", mimeType = "audio/webm", bitrate = 160_000, headers = emptyMap()))
    }
    private val repo = StreamRepository(api)

    private suspend fun until(what: () -> Boolean) = withTimeout(3_000) { while (!what()) kotlinx.coroutines.delay(5) }

    @Test fun `a song someone tapped does not wait for a guess, which is given up`() = runBlocking<Unit> {
        val guess = launch(Dispatchers.IO) { repo.prefetch("slowguess__") }
        until { "slowguess__" in started }
        assertEquals("https://x/tapped", withTimeout(3_000) { repo.resolve("tapped") }.url)
        until { "slowguess__" in stopped }
        guess.join()
    }

    @Test fun `a song nobody waits for any more is given up`() = runBlocking<Unit> {
        val skipped = launch(Dispatchers.IO) { repo.resolve("slow1") }
        until { "slow1" in started }
        skipped.cancelAndJoin()
        until { "slow1" in stopped }
    }

    @Test fun `two who want the same song share the work, and one leaving does not end it`() = runBlocking<Unit> {
        val go = CompletableDeferred<Unit>()
        var asked = 0
        val shared = StreamRepository { asked++; go.await(); api.formatsFor("shared") }
        val leaves = launch(Dispatchers.IO) { shared.resolve("s") }
        until { asked == 1 }
        val stays = async(Dispatchers.IO) { shared.resolve("s") }
        kotlinx.coroutines.delay(50)
        leaves.cancelAndJoin()
        go.complete(Unit)
        assertEquals("https://x/shared", withTimeout(3_000) { stays.await() }.url)
        assertEquals(1, asked)
    }

    @Test fun `a guess that is then tapped carries on`() = runBlocking<Unit> {
        val go = CompletableDeferred<Unit>()
        var asked = 0
        val shared = StreamRepository { id -> asked++; if (id == "guessed____") go.await(); api.formatsFor(id) }
        val guess = launch(Dispatchers.IO) { shared.prefetch("guessed____") }
        until { asked == 1 }
        val tapped = async(Dispatchers.IO) { shared.resolve("guessed____") }
        kotlinx.coroutines.delay(50)
        shared.resolve("another")
        go.complete(Unit)
        assertEquals("https://x/guessed____", withTimeout(3_000) { tapped.await() }.url)
        assertEquals(2, asked)
        guess.join()
    }
}

class VisionOsPlayerApiTest {
    private val asked = ArrayList<String?>()
    private var visitors = 0
    private val refused = HashSet<String>()
    private var status = "OK"
    private var offline = false

    private val api = VisionOsPlayerApi(
        ask = { path, _, visitor ->
            if (offline) throw java.net.UnknownHostException("www.youtube.com")
            if (path == "visitor_id") """{"responseContext":{"visitorData":"v${++visitors}"}}""" else {
                asked += visitor
                val s = if (visitor in refused) "LOGIN_REQUIRED" else status
                """{"playabilityStatus":{"status":"$s"},"streamingData":{"adaptiveFormats":[{"itag":251,"mimeType":"audio/webm","bitrate":160000,"url":"u","contentLength":"9000"}]}}"""
            }
        },
        tail = { _, _ -> 206 },
    )

    @Test fun `a refused visitor is swapped for another, and one that works is kept`() = runBlocking<Unit> {
        refused += listOf("v1", "v2", "v3")
        assertEquals("u", api.formatsFor("a").single().url)
        api.formatsFor("b")
        assertEquals(listOf("v1", "v2", "v3", "v4", "v4"), asked)
    }

    @Test fun `it gives up after a few refusals, and does not keep the last one`() = runBlocking<Unit> {
        refused += (1..50).map { "v$it" }
        assertTrue(runCatching { api.formatsFor("a") }.isFailure)
        val before = visitors
        assertTrue(before in 4..8)
        refused.clear()
        api.formatsFor("b")
        assertEquals("v${before + 1}", asked.last())
    }

    @Test fun `a song that cannot be had this way is not asked for again`() = runBlocking<Unit> {
        status = "UNPLAYABLE"
        assertTrue(runCatching { api.formatsFor("a") }.isFailure)
        assertEquals(1, asked.size)
    }

    @Test fun `offline is said at once`() = runBlocking<Unit> {
        offline = true
        assertTrue(runCatching { api.formatsFor("a") }.exceptionOrNull() is IOException)
        assertEquals(0, visitors)
    }
}
