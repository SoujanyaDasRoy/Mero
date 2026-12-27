package com.mero.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException

/**
 * Resolves streams straight from InnerTube's `/player`, anonymously, in about
 * half a second — where the yt-dlp path takes ten seconds.
 *
 * ## Why this client
 *
 * The choice of InnerTube client is not cosmetic: it decides whether YouTube
 * will serve the whole file. Measured against one 3.34 MB track, requesting
 * byte ranges from the URL each client minted:
 *
 * | client      | `bytes=0-1000000` | `bytes=2000000-2100000` | tail |
 * |-------------|-------------------|-------------------------|------|
 * | `IOS`       | 206               | **403**                 | 403  |
 * | `ANDROID`   | 206               | **403**                 | 403  |
 * | `VISIONOS`  | 206               | 206                     | 206  |
 *
 * A capped URL does not fail at resolve time. It plays for about a minute and
 * then dies — which is exactly the "~51s streaming pause" this project chased
 * for two releases, and exactly what an earlier "instant playback" change
 * reintroduced by treating a fast `/player` response as a working one.
 *
 * `visitorData` is not optional here either. Without a fresh one this client
 * answers `LOGIN_REQUIRED` for most videos; with one, it answered OK for every
 * video tried. It is an anonymous per-session id, not a credential — no
 * account is involved, so CLAUDE.md constraint 1 still holds.
 *
 * ## Why it is allowed to be wrong
 *
 * YouTube can change which clients it throttles whenever it likes, and the
 * failure is silent. So this never asserts that its own output is good: it
 * [verifies] the URL is fully fetchable before returning, and anything short
 * of that throws, which drops the caller back to yt-dlp.
 */
class VisionOsPlayerApi(
    /** Posts a body to `/youtubei/v1/<path>` as a visitor and gives back the answer. */
    private val ask: (path: String, body: String, visitor: String?) -> String = ::askOverHttp,
    /** What the CDN answers when asked for the end of the file. */
    private val tail: (url: String, contentLength: Long) -> Int = ::tailOverHttp,
) : PlayerApi {

    /** The visitor YouTube last served. One that works goes on working; a refused one stays refused, so it is never kept. */
    @Volatile
    private var visitorData: String? = null

    /** YouTube will not give this song to anyone asking this way. */
    private class NotThisWay(message: String) : IOException(message)

    /**
     * On a bad day YouTube refuses one new visitor in four, for no reason to do with the song. Each try costs about half a
     * second and yt-dlp ten or more, so it is worth several. [PATIENCE_MS] keeps a bad connection from using up the time
     * yt-dlp needs.
     */
    override suspend fun formatsFor(videoId: String): List<AudioFormat> =
        withContext(Dispatchers.IO) {
            var last: Throwable? = null
            val formats = withTimeoutOrNull(PATIENCE_MS) {
                repeat(TRIES) {
                    runCatchingCancellable {
                        val visitor = visitorData ?: freshVisitorData()
                        visitorData = null
                        resolve(videoId, visitor).also { visitorData = visitor }
                    }.onSuccess { return@withTimeoutOrNull it }.onFailure {
                        last = it
                        if (it is NotThisWay || it is UnknownHostException) throw it
                    }
                }
                null
            }
            formats ?: throw IOException("no answer worth having for $videoId", last)
        }

    private suspend fun resolve(videoId: String, visitor: String): List<AudioFormat> {
        val body = """
            {"context":{"client":{$CLIENT,"hl":"en","gl":"US","visitorData":"$visitor"}},
             "videoId":"$videoId","contentCheckOk":true,"racyCheckOk":true}
        """.trimIndent()
        val response = post("player", body, visitor)

        val status = response["playabilityStatus"]?.jsonObject
            ?.get("status")?.jsonPrimitive?.content
        when (status) {
            "OK" -> Unit
            "LOGIN_REQUIRED" -> throw IOException("this visitor was refused")
            else -> throw NotThisWay("playabilityStatus=$status for $videoId")
        }

        val formats = response["streamingData"]?.jsonObject
            ?.get("adaptiveFormats")?.jsonArray
            ?.mapNotNull { element ->
                val format = element.jsonObject
                val mime = format["mimeType"]?.jsonPrimitive?.content ?: return@mapNotNull null
                if (!mime.startsWith("audio/")) return@mapNotNull null
                // No `url` means the format is behind a signature cipher, which
                // needs the JS player to unscramble. Not this path's job.
                val url = format["url"]?.jsonPrimitive?.content ?: return@mapNotNull null
                AudioFormat(
                    itag = format["itag"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                    url = url,
                    mimeType = mime,
                    bitrate = format["bitrate"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                    headers = mapOf("User-Agent" to USER_AGENT),
                ) to (format["contentLength"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L)
            }
            .orEmpty()

        if (formats.isEmpty()) throw NotThisWay("no direct audio urls for $videoId")

        // Verify the one that will actually be played, not merely the first.
        val best = formats.maxByOrNull { it.first.bitrate }!!
        verify(best.first.url, best.second)
        return formats.map { it.first }
    }

    /**
     * Confirms the CDN will serve the end of the file, not just the opening.
     *
     * Two kilobytes and one round trip — cheap next to the ten seconds this
     * whole path exists to avoid, and the only thing standing between a
     * throttled URL and a track that stops halfway through.
     */
    private suspend fun verify(url: String, contentLength: Long) {
        if (contentLength <= 0L) error("no contentLength to verify against")
        val code = askAgain(ASK_AGAIN_MS) { tail(url, contentLength) }
        if (code != 206) throw IOException("throttled url: tail request returned $code")
    }

    /** Anonymous per-session id. No account, no cookie. */
    private suspend fun freshVisitorData(): String {
        val body = """{"context":{"client":{$CLIENT,"hl":"en","gl":"US"}}}"""
        val id = post("visitor_id", body, null)["responseContext"]?.jsonObject
            ?.get("visitorData")?.jsonPrimitive?.content
            ?: error("no visitorData in visitor_id response")
        return id
    }

    private suspend fun post(path: String, body: String, visitor: String?): JsonObject =
        json.parseToJsonElement(askAgain(ASK_AGAIN_MS) { ask(path, body, visitor) }).jsonObject

    private companion object {
        const val BASE = "https://www.youtube.com/youtubei/v1"
        const val CLIENT_VERSION = "1.02"
        const val CLIENT_NAME_ID = "101"
        const val USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 " +
                "(KHTML, like Gecko) Version/26.0 Safari/605.1.15"
        val CLIENT = """
            "clientName":"VISIONOS","clientVersion":"$CLIENT_VERSION","deviceMake":"Apple",
            "deviceModel":"RealityDevice17,1","osName":"visionOS","osVersion":"26.5.23O471",
            "userAgent":"$USER_AGENT"
        """.trimIndent().replace("\n", "")
        const val TIMEOUT_MS = 8_000
        /** Answers come within a second; after this long the same is asked again on another connection. */
        const val ASK_AGAIN_MS = 2_000L
        const val TRIES = 6
        const val PATIENCE_MS = 14_000L

        /** One request on a connection of its own while it lasts: `HttpURLConnection` speaks HTTP/1. */
        fun askOverHttp(path: String, body: String, visitor: String?): String {
            val conn = (URL("$BASE/$path?prettyPrint=false").openConnection() as HttpURLConnection)
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("X-Youtube-Client-Name", CLIENT_NAME_ID)
            conn.setRequestProperty("X-Youtube-Client-Version", CLIENT_VERSION)
            visitor?.let { conn.setRequestProperty("X-Goog-Visitor-Id", it) }
            conn.outputStream.use { it.write(body.toByteArray()) }
            if (conn.responseCode != 200) throw IOException("innertube $path returned ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        }

        fun tailOverHttp(url: String, contentLength: Long): Int {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Range", "bytes=${contentLength - 2000}-${contentLength - 1}")
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
            }
            return try { conn.responseCode } finally { conn.disconnect() }
        }
        val json = Json { ignoreUnknownKeys = true }
    }
}
