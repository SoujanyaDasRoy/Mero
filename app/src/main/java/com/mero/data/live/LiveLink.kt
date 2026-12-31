package com.mero.data.live

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.random.Random

/** What plays on this phone, as it is told to the person's other devices. [at] is this phone's clock. */
data class Said(
    val video: String,
    val title: String,
    val artist: String,
    val thumb: String?,
    val durationMs: Long,
    val positionMs: Long,
    val playing: Boolean,
    val speed: Float,
    val at: Long,
)

private const val DRIFT_MS = 500L

/** Whether the others need to hear this, or can work it out from what they were [last] told. */
fun isNews(last: Said?, now: Said?): Boolean {
    if (last == null || now == null) return last != now
    if (last.video != now.video || last.playing != now.playing || last.speed != now.speed || last.durationMs != now.durationMs) return true
    val gone = if (last.playing) ((now.at - last.at) * last.speed).toLong() else 0L
    return abs(now.positionMs - (last.positionMs + gone)) > DRIFT_MS
}

/**
 * The connection to the share site over which this Mero ID's devices hear of each other as things happen
 * (docs/share-site/cloudflare/functions/api/live.js): what plays here goes out, and a "pause" (the music goes on at the
 * computer) or "the library changed" comes in.
 *
 * Held only while music plays or Mero is on screen, and for [LINGER_MS] after, so a phone in a pocket keeps nothing open.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveLink(
    scope: CoroutineScope,
    private val site: String,
    token: Flow<String?>,
    private val onLibraryChanged: () -> Unit,
) {
    val onScreen = MutableStateFlow(false)
    private val playing = MutableStateFlow(false)

    private val _pause = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Another device plays on from here: this phone goes quiet. */
    val pause: SharedFlow<Unit> = _pause

    private val _friends = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Something among friends to look at now: "host" (the one followed), "wants" (a listener asks) or "friends". */
    val friends: SharedFlow<String> = _friends
    /** Whether that word would arrive; without it, look every now and then instead. */
    val connected: Boolean get() = socket != null

    private var latest: Said? = null
    private var sent: Said? = null
    private var socket: WebSocket? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private val client by lazy {
        // a ping that is not answered ends the connection: a network that changed leaves it looking open
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).pingInterval(50, TimeUnit.SECONDS).build()
    }

    init {
        scope.launch {
            combine(onScreen, playing) { a, b -> a || b }.distinctUntilChanged()
                .transformLatest { wanted ->
                    if (!wanted) delay(LINGER_MS)
                    emit(wanted)
                }
                .distinctUntilChanged()
                // another Mero ID on this phone: the connection must not go on under the old one
                .combine(token) { wanted, mine -> mine.takeIf { wanted } }.distinctUntilChanged()
                .collectLatest { if (it != null) stay(it) }
        }
    }

    /** What plays here now; null for nothing, or for what the others could not play (a file on the phone, an episode). */
    @Synchronized
    fun say(now: Said?) {
        latest = now
        playing.value = now?.playing == true
        if (socket != null) flush() else if (now != null) wake.trySend(Unit)
    }

    @Synchronized
    private fun flush() {
        val ws = socket ?: return
        val now = latest
        if (!isNews(sent, now)) return
        val line = JSONObject().put("t", "now").put("video", now?.video ?: JSONObject.NULL)
        if (now != null) {
            line.put("title", now.title).put("artist", now.artist).put("thumb", now.thumb ?: JSONObject.NULL)
                .put("dur", now.durationMs).put("pos", now.positionMs + if (now.playing) ((System.currentTimeMillis() - now.at) * now.speed).toLong() else 0L)
                .put("playing", now.playing).put("speed", now.speed.toDouble())
        }
        if (ws.send(line.toString())) sent = now
    }

    @Synchronized
    private fun use(ws: WebSocket) {
        socket = ws
        sent = null
        flush()
    }

    /** Only if it is still the one in use: a connection can report its end after the next one has begun. */
    @Synchronized
    private fun drop(ws: WebSocket) {
        if (socket === ws) socket = null
    }

    private suspend fun stay(mine: String) {
        var wait = 1_000L
        while (true) {
            val since = System.nanoTime()
            val code = connection(mine)
            wait = when {
                code == REPLACED -> LONGEST_WAIT_MS // two phones restored from one backup must not keep throwing each other out
                System.nanoTime() - since > LONGEST_WAIT_MS * 1_000_000 -> 1_000L
                else -> (wait * 2).coerceAtMost(LONGEST_WAIT_MS)
            }
            // a song that starts meanwhile is worth a try at once, but not the moment after the last one failed
            delay(1_000 + Random.nextLong(1_000))
            withTimeoutOrNull(wait) { wake.receive() }
        }
    }

    /** One connection, until it ends; the site's reason, or null when it was lost. */
    private suspend fun connection(token: String): Int? = suspendCancellableCoroutine { over ->
        val request = Request.Builder().url("$site/api/live").header("Authorization", "Bearer $token").build()
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i("MeroLive", "connected")
                use(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                when (val t = runCatching { JSONObject(text).optString("t") }.getOrNull()) {
                    "host", "wants", "friends" -> _friends.tryEmit(t)
                    "pause" -> _pause.tryEmit(Unit)
                    "lib" -> onLibraryChanged()
                    // on connecting: any of it may have changed meanwhile
                    "hi" -> {
                        onLibraryChanged()
                        _friends.tryEmit("friends")
                        _friends.tryEmit("host")
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                end(webSocket, code)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.i("MeroLive", "lost: ${response?.code ?: t}")
                end(webSocket, null)
            }

            private fun end(webSocket: WebSocket, code: Int?) {
                drop(webSocket)
                if (over.isActive) over.resume(code)
            }
        })
        over.invokeOnCancellation {
            drop(ws)
            ws.close(1000, null)
        }
    }

    private companion object {
        /** A song paused here can still be picked up at the computer for this long. */
        const val LINGER_MS = 10 * 60_000L
        const val LONGEST_WAIT_MS = 60_000L
        const val REPLACED = 4000
    }
}
