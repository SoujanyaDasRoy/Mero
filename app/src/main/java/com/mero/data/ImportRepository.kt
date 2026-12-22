package com.mero.data

import android.net.Uri
import com.mero.domain.Song
import com.zionhuang.innertube.YouTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** What an import produced, including what it could not match. */
data class ImportResult(
    val name: String,
    val songs: List<Song>,
    val unmatched: List<String>,
    /** Spotify showed only its first 100 songs, so a longer playlist came in short. */
    val capped: Boolean = false,
)

/**
 * Brings a playlist in from YouTube Music or Spotify.
 *
 * The two are not symmetric, and the asymmetry is inherent rather than a gap
 * to close later:
 *
 *  - **YouTube** is a direct import. The tracks are the tracks, ids included.
 *  - **Spotify is metadata only** (CLAUDE.md constraint 6). Its audio is
 *    Widevine-protected and Mero does not touch it, so every Spotify track has
 *    to be *re-found* on YouTube by title and artist. Some will not match, and
 *    a few will match the wrong thing; [ImportResult.unmatched] reports the
 *    first case honestly rather than silently shipping a shorter playlist.
 */
class ImportRepository(private val searchRepository: SearchRepository) {

    // ---------------------------------------------------------------- YouTube

    suspend fun importYouTube(url: String): Result<ImportResult> = runCatchingCancellable {
        val id = youTubePlaylistId(url) ?: error("That does not look like a YouTube playlist link.")
        val first = withContext(Dispatchers.IO) { parsePlaylistChunk(browsePlaylist(browseId = "VL$id")) }
        val songs = LinkedHashMap<String, Song>()
        first.songs.forEach { songs.putIfAbsent(it.id, it) }

        var next = first.next
        var fetched = 1
        while (next != null && fetched < MAX_PAGES) {
            // A page that will not load ends the list there: what came before is still worth importing.
            val more = runCatching { withContext(Dispatchers.IO) { parsePlaylistChunk(browsePlaylist(continuation = next)) } }
                .getOrNull()?.takeIf { it.songs.isNotEmpty() } ?: break
            more.songs.forEach { songs.putIfAbsent(it.id, it) }
            next = more.next
            fetched++
        }
        require(songs.isNotEmpty()) { "That YouTube playlist contains no playable tracks." }
        ImportResult(first.title ?: "YouTube playlist", songs.values.toList(), emptyList())
    }

    /** Handles `?list=`, `/playlist/`, and a bare id. */
    fun youTubePlaylistId(input: String): String? {
        val trimmed = input.trim()
        Uri.parse(trimmed).getQueryParameter("list")
            ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{12,}")) }
            ?.let { return it }
        Uri.parse(trimmed).pathSegments
            .zipWithNext()
            .firstOrNull { (parent, _) -> parent.equals("playlist", ignoreCase = true) }
            ?.second
            ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{12,}")) }
            ?.let { return it }
        return trimmed.takeIf { it.matches(Regex("[A-Za-z0-9_-]{12,}")) }
    }

    // ---------------------------------------------------------------- Spotify

    fun spotifyPlaylistId(input: String): String? {
        val trimmed = input.trim()
        Regex("^spotify:playlist:([A-Za-z0-9]{22})").find(trimmed)?.let { return it.groupValues[1] }
        Uri.parse(trimmed).pathSegments
            .zipWithNext()
            .firstOrNull { (parent, _) -> parent.equals("playlist", ignoreCase = true) }
            ?.second
            ?.takeIf { it.matches(Regex("[A-Za-z0-9]{22}")) }
            ?.let { return it }
        return trimmed.takeIf { it.matches(Regex("[A-Za-z0-9]{22}")) }
    }

    /**
     * Reads a public playlist from the page Spotify serves for embedding one on a website: no account, no keys.
     *
     * Spotify's Web API stopped handing a newer app anyone else's playlist in February 2026, so the client-id-and-secret
     * route this used to take returns nothing. The embed page shows the first [SPOTIFY_SHOWN] songs of a longer
     * playlist, and [ImportResult.capped] says when that is all there was to read.
     */
    suspend fun importSpotify(
        url: String,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result<ImportResult> = runCatchingCancellable {
        val id = spotifyPlaylistId(url) ?: error("That does not look like a Spotify playlist link.")
        val (name, tracks) = withContext(Dispatchers.IO) { spotifyEmbed(id) }

        val results = coroutineScope {
            val limiter = Semaphore(4)
            tracks.mapIndexed { index, track ->
                async {
                    limiter.withPermit {
                        val match = searchRepository.search("${track.title} ${track.artist}")
                            .getOrNull()
                            ?.firstOrNull()
                        onProgress(index + 1, tracks.size)
                        track to match
                    }
                }
            }.awaitAll()
        }
        val found = results.mapNotNull { it.second }.distinctBy { it.id }
        val missing = results.filter { it.second == null }
            .map { "${it.first.title} — ${it.first.artist}" }
        ImportResult(name, found, missing, capped = tracks.size >= SPOTIFY_SHOWN)
    }

    private fun spotifyEmbed(playlistId: String): Pair<String, List<SpotifyTrack>> {
        val conn = (URL("https://open.spotify.com/embed/playlist/$playlistId").openConnection() as HttpURLConnection)
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        when (val code = conn.responseCode) {
            200 -> Unit
            404 -> throw IOException("Spotify has no such playlist, or it is private.")
            429 -> throw IOException("Spotify asked Mero to slow down. Try again in a little while.")
            else -> throw IOException("Spotify answered $code for that playlist.")
        }
        val html = conn.inputStream.bufferedReader().use { it.readText() }
        return parseSpotifyEmbed(html)
            ?: throw IOException("Mero couldn't read that playlist. It may be private, empty, or Spotify changed its page.")
    }

    private companion object {
        const val MAX_PAGES = 10
    }
}

enum class ImportSource { YOUTUBE, SPOTIFY }

/** Which service a pasted playlist link is from, or null when it is not a playlist link Mero can import. */
fun importSourceOf(text: String): ImportSource? {
    val t = text.trim()
    return when {
        Regex("spotify.*playlist", RegexOption.IGNORE_CASE).containsMatchIn(t) -> ImportSource.SPOTIFY
        Regex("(youtube\\.com|youtu\\.be).*([?&]list=|/playlist)", RegexOption.IGNORE_CASE).containsMatchIn(t) -> ImportSource.YOUTUBE
        Regex("(PL|RD|OLAK5uy_|UU|FL)[A-Za-z0-9_-]{10,}").matches(t) -> ImportSource.YOUTUBE
        else -> null
    }
}

/** How many songs Spotify's public page lists, however long the playlist is. */
const val SPOTIFY_SHOWN = 100

data class SpotifyTrack(val title: String, val artist: String)

private val embedJson = Json { ignoreUnknownKeys = true }

/**
 * The playlist's name and songs from the embed page's text, or null when the page holds none (a private or missing
 * playlist, or Spotify changed the page). Only the first artist is kept: it is what finds the song again.
 * The Rust twin is `embed_tracks`; both read docs/import-vectors/spotify-embed.html.
 */
fun parseSpotifyEmbed(html: String): Pair<String, List<SpotifyTrack>>? {
    val json = html.substringAfter("<script id=\"__NEXT_DATA__\" type=\"application/json\">", "")
        .substringBefore("</script>", "").takeIf { it.isNotEmpty() } ?: return null
    val playlist = runCatching {
        embedJson.parseToJsonElement(json).jsonObject["props"]!!.jsonObject["pageProps"]!!.jsonObject["state"]!!
            .jsonObject["data"]!!.jsonObject["entity"]!!.jsonObject
    }.getOrNull() ?: return null
    val tracks = playlist["trackList"]?.jsonArray?.mapNotNull { t ->
        val title = t.jsonObject["title"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        // ponytail: "Tyler, The Creator" is cut to "Tyler"; the search still finds the song.
        val artist = t.jsonObject["subtitle"]?.jsonPrimitive?.content.orEmpty().substringBefore(',').trim()
        SpotifyTrack(title, artist)
    }.orEmpty()
    return tracks.takeIf { it.isNotEmpty() }
        ?.let { (playlist["name"]?.jsonPrimitive?.content ?: "Spotify playlist") to it }
}
