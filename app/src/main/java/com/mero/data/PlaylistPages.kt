package com.mero.data

import com.mero.domain.Song
import com.zionhuang.innertube.YouTube
import com.zionhuang.innertube.models.MusicResponsiveListItemRenderer
import com.zionhuang.innertube.models.YouTubeClient
import com.zionhuang.innertube.pages.PlaylistPage
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Reading a playlist a page at a time, around the vendored library rather than through it.
 *
 * The library's `YouTube.playlist` cannot read a playlist of more than about 100 songs: YouTube now ends the list with
 * a `continuationItemRenderer` row, which the library's model has no place for, so decoding the whole page fails.
 * `innertube/` is never edited (CLAUDE.md constraint 3), so this asks the same anonymous endpoint (no cookie, no
 * sign-in, constraint 1) and reads the answer as plain JSON, handing each song row to the library's own mapper.
 * The Rust twin is `parsers::playlist_continuation`; both read docs/import-vectors/playlist-*.json.
 */
internal class PlaylistChunk(val title: String?, val songs: List<Song>, val next: String?)

// The library's own settings: its nullable fields are absent, not null, in YouTube's answers.
@OptIn(ExperimentalSerializationApi::class)
private val lenient = Json { ignoreUnknownKeys = true; explicitNulls = false }

private fun JsonElement.findAll(key: String, into: MutableList<JsonElement> = mutableListOf()): List<JsonElement> {
    when (this) {
        is JsonObject -> forEach { (k, v) -> if (k == key) into += v; v.findAll(key, into) }
        is JsonArray -> forEach { it.findAll(key, into) }
        else -> Unit
    }
    return into
}

private fun JsonElement.token(): String? = findAll("continuationItemRenderer").firstNotNullOfOrNull {
    it.at("continuationEndpoint", "continuationCommand", "token")
}

private fun JsonElement.at(vararg path: String): String? =
    path.fold(this as JsonElement?) { e, k -> (e as? JsonObject)?.get(k) }
        .let { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotEmpty) }

/** The songs on one page of a playlist (the first, or a later one) and the token for the page after it, if any. */
internal fun parsePlaylistChunk(root: JsonElement): PlaylistChunk {
    val shelves = root.findAll("musicPlaylistShelfRenderer") + root.findAll("musicPlaylistShelfContinuation")
    val scope = shelves.ifEmpty { listOf(root) }
    val songs = scope.flatMap { it.findAll("musicResponsiveListItemRenderer") }.mapNotNull {
        runCatching {
            PlaylistPage.fromMusicResponsiveListItemRenderer(lenient.decodeFromJsonElement(MusicResponsiveListItemRenderer.serializer(), it))
        }.getOrNull()?.toDomain()
    }
    // The shelf's own token (older shape on the shelf, newer as its last row); never the page's, which loads "related".
    val next = scope.firstNotNullOfOrNull { s ->
        s.jsonObject["continuations"]?.jsonArray?.firstOrNull()?.at("nextContinuationData", "continuation") ?: s.token()
    }
    val title = (root.findAll("musicResponsiveHeaderRenderer") + root.findAll("musicDetailHeaderRenderer"))
        .firstNotNullOfOrNull { h ->
            h.jsonObject["title"]?.jsonObject?.get("runs")?.jsonArray?.firstOrNull()?.at("text")
        }
    return PlaylistChunk(title, songs, next)
}

/** One anonymous browse call: a playlist's first page (`browseId` = "VL<id>") or a later one (`continuation`). */
internal fun browsePlaylist(browseId: String? = null, continuation: String? = null): JsonElement {
    val client = YouTubeClient.WEB_REMIX
    val query = buildString {
        append("key=${client.api_key}&prettyPrint=false")
        continuation?.let { URLEncoder.encode(it, "UTF-8").let { t -> append("&ctoken=$t&continuation=$t&type=next") } }
    }
    val body = buildJsonObject {
        put("context", buildJsonObject {
            put("client", buildJsonObject {
                put("clientName", client.clientName)
                put("clientVersion", client.clientVersion)
                put("gl", YouTube.locale.gl)
                put("hl", YouTube.locale.hl)
                put("visitorData", YouTube.visitorData)
            })
        })
        browseId?.let { put("browseId", it) }
        continuation?.let { put("continuation", it) }
    }
    val conn = URL("https://music.youtube.com/youtubei/v1/browse?$query").openConnection() as HttpURLConnection
    try {
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 15_000
        conn.readTimeout = 25_000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("X-YouTube-Client-Name", client.clientName)
        conn.setRequestProperty("X-YouTube-Client-Version", client.clientVersion)
        conn.setRequestProperty("x-origin", "https://music.youtube.com")
        client.referer?.let { conn.setRequestProperty("Referer", it) }
        conn.setRequestProperty("User-Agent", client.userAgent)
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        if (code == 404) throw IOException("YouTube has no such playlist, or it is private.")
        if (code != 200) throw IOException("YouTube answered $code for that playlist.")
        return Json.parseToJsonElement(conn.inputStream.bufferedReader().use { it.readText() })
    } finally {
        conn.disconnect()
    }
}
