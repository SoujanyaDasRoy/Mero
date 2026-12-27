package com.mero.data

import android.util.Log
import com.zionhuang.innertube.InnerTube
import com.zionhuang.innertube.YouTube
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttpConfig
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Protocol

/**
 * Asks, and asks again alongside each time [waitMs] passes with nothing back, [most] times in all. The first good answer
 * counts; when every one failed, the last failure is thrown.
 *
 * Some connections go silent for a minute or more, and a second one is usually fine. Waiting the first one out is what
 * made songs take half a minute. Only for questions that are harmless to ask twice.
 *
 * An [ask] still waiting when the answer is in is left behind, not waited for: a blocking read cannot be interrupted, and
 * ends by its own timeout.
 */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun <T> askAgain(waitMs: Long, most: Int = 3, ask: suspend () -> T): T {
    val scope = CoroutineScope(currentCoroutineContext().minusKey(Job) + SupervisorJob())
    val answers = Channel<Result<T>>(most)
    var asked = 0
    var failed = 0
    fun askOnce() {
        asked++
        scope.launch { answers.trySend(runCatching { ask() }) }
    }
    try {
        askOnce()
        while (true) {
            val answer = select<Result<T>?> {
                answers.onReceive { it }
                if (asked < most) onTimeout(waitMs) { null }
            }
            if (answer == null) {
                askOnce()
                continue
            }
            if (answer.isSuccess || ++failed == asked) return answer.getOrThrow()
        }
    } finally {
        scope.cancel()
    }
}

/** A question to YouTube Music, asked again when a connection has gone silent. Only works with [separateConnections]. */
suspend fun <T> askYouTube(call: suspend () -> Result<T>): Result<T> = runCatchingCancellable {
    askAgain(waitMs = 2_000) { call().getOrThrow() }
}

/**
 * Has the client in `innertube/` speak HTTP/1. Over HTTP/2 it puts every search, link and "play more like this" on one
 * connection, the repeats included, so when that went silent they all waited 15 s or more. Over HTTP/1 a repeat gets a
 * connection of its own. Call before the first request: the settings are read when that is made.
 *
 * The module is never edited and offers no such setting (its `proxy` does nothing), hence the reflection, with a keep rule in
 * `proguard-rules.pro`. If a re-sync renames a field this returns false, its test fails, and the app works as it did before.
 */
fun separateConnections(): Boolean = runCatching {
    val innerTube = YouTube::class.java.getDeclaredField("innerTube").apply { isAccessible = true }.get(YouTube)
    val client = InnerTube::class.java.getDeclaredField("httpClient").apply { isAccessible = true }.get(innerTube) as HttpClient
    (client.engine.config as OkHttpConfig).config {
        protocols(listOf(Protocol.HTTP_1_1))
        connectionPool(ConnectionPool(1, 5, TimeUnit.MINUTES)) // a silence kills the idle ones too: with five, all repeats got a dead one
        dispatcher(Dispatcher().apply { maxRequestsPerHost = 20 }) // 5 by default, which a few silent ones would use up
        readTimeout(8, TimeUnit.SECONDS)
    }
}.onFailure { Log.w("MeroStream", "innertube keeps its own connection settings", it) }.isSuccess
