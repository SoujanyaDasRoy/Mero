package com.mero.playback

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.media3.datasource.DataSource
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * On-disk cache of the audio itself, so a track played once starts instantly
 * the next time — no extraction, no download.
 *
 * Keyed on `videoId`, never on URL. Media3's default key factory uses the URI,
 * and YouTube's signed URLs rotate roughly every six hours, so the default
 * would treat every play of the same song as a new file and silently
 * re-download all of it. CLAUDE.md constraint 5.
 *
 * The cache sits *above* [StreamResolver]: what reaches it is still
 * `mero://<videoId>`, and the swap for a real CDN URL happens below, only on a
 * miss. That is what makes the key stable across URL expiry for free.
 */
object MediaCache {

    private const val MAX_BYTES = 512L * 1024 * 1024

    /** Enough for playback to start while the rest streams in behind it. */
    const val WARM_BYTES = 1_500_000L

    @Volatile
    private var instance: SimpleCache? = null

    @Volatile
    private var downloads: SimpleCache? = null

    @Volatile
    private var database: StandaloneDatabaseProvider? = null

    /** One for both caches: on a new install two of them making the same database at once left one cache unusable. */
    private fun database(context: Context) = synchronized(this) {
        database ?: StandaloneDatabaseProvider(context.applicationContext).also { database = it }
    }

    fun get(context: Context): SimpleCache = instance ?: synchronized(this) {
        instance ?: SimpleCache(
            File(context.applicationContext.cacheDir, "media"),
            LeastRecentlyUsedCacheEvictor(MAX_BYTES),
            database(context),
        ).also { instance = it }
    }

    /**
     * Downloads live in their own cache with no evictor, and under filesDir
     * rather than cacheDir: content the user asked to keep must not be thrown
     * away to make room for something streamed, and Android is entitled to
     * delete cacheDir whenever it likes.
     */
    fun downloads(context: Context): SimpleCache = downloads ?: synchronized(this) {
        downloads ?: SimpleCache(
            File(context.applicationContext.filesDir, "downloads"),
            androidx.media3.datasource.cache.NoOpCacheEvictor(),
            database(context),
        ).also { downloads = it }
    }

    fun isDownloaded(videoId: String): Boolean =
        downloads?.getCachedSpans(videoId)?.isNotEmpty() == true

    /** Playback: downloads first, so a downloaded track never touches the network, then the streaming cache over [upstream]. */
    fun reading(downloads: Cache, streamed: Cache, upstream: DataSource.Factory): CacheDataSource.Factory {
        val streaming = CacheDataSource.Factory()
            .setCache(streamed)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheKeyFactory(keyFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return CacheDataSource.Factory()
            .setCache(downloads)
            // Read only. Left out, whatever streams past is written into the downloads too, where nothing ever removes it:
            // a piece of one version of a song stayed in front of every later one, and the song broke at the join each time.
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(streaming)
            .setCacheKeyFactory(keyFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /**
     * Removes what is in the download cache but was never downloaded, or only partly. Up to 1.17.3, every streamed song was
     * also written there, for good.
     */
    fun clearStrays(downloads: Cache, keep: Set<String>) {
        (downloads.keys.toSet() - keep).forEach { key -> runCatching { downloads.removeResource(key) } }
    }

    fun removeDownload(videoId: String) {
        val cache = downloads ?: return
        cache.getCachedSpans(videoId).toList().forEach { runCatching { cache.removeSpan(it) } }
    }

    /** Removes every persistent download while keeping the cache handle valid. */
    fun clearDownloads() {
        downloads?.let { cache ->
            cache.keys.toList().forEach { key ->
                runCatching { cache.removeResource(key) }
            }
        }
    }

    /**
     * Empties the streaming cache through the live [SimpleCache].
     *
     * Deleting the directory instead leaves the cache's index and its content
     * database describing files that are no longer there, and SimpleCache holds
     * a lock on that folder for the process's lifetime — so the next read finds
     * an entry, fails to open it, and playback breaks until the app restarts.
     */
    fun clearStreaming() {
        instance?.let { cache ->
            cache.keys.toList().forEach { key -> runCatching { cache.removeResource(key) } }
        }
    }

    /** Drops a partial streaming resource after a CDN/cache read failure. */
    fun invalidateStreaming(videoId: String) {
        instance?.removeResource(videoId)
    }

    /**
     * Pulls a whole track into the download cache. Blocking, and reports
     * progress as a fraction so the UI can show something moving.
     */
    fun download(
        factory: CacheDataSource.Factory,
        videoId: String,
        /** Where the audio is, when it is not a YouTube track — a podcast episode. */
        sourceUri: String? = null,
        onProgress: (Float) -> Unit,
    ) {
        factory.cache?.removeResource(videoId) // what a cut-off download left may be of another version of the song
        // Keyed by the song id whatever the address, so playback — which keys
        // the same way — finds it.
        val spec = DataSpec.Builder()
            .setUri(sourceUri ?: ("mero://" + videoId))
            .setKey(videoId)
            .build()
        CacheWriter(
            factory.createDataSource(),
            spec,
            null,
        ) { requestLength, bytesCached, _ ->
            if (requestLength > 0) onProgress(bytesCached.toFloat() / requestLength)
        }.cache()
    }

    /** Copies a fully cached track into the user's selected SAF folder. */
    fun exportDownload(
        context: Context,
        folderUri: Uri,
        videoId: String,
        title: String,
        artist: String,
    ) {
        val cache = downloads ?: error("Download cache is not initialized")
        val folder = runCatching { DocumentFile.fromTreeUri(context, folderUri) }.getOrNull()
            ?: error("Selected download folder is no longer available or accessible")
        val fileName = "Mero-${videoId}-${safeName(title)}-${safeName(artist)}.webm"
        folder.findFile(fileName)?.delete()
        val file = folder.createFile("audio/webm", fileName)
            ?: error("Could not create a file in the selected folder")
        val source = CacheDataSource.Factory()
            .setCache(cache)
            .setCacheKeyFactory(keyFactory)
            .setUpstreamDataSourceFactory(DataSource.Factory { error("Track is not fully cached") })
            .createDataSource()
        val spec = DataSpec.Builder().setUri("mero://$videoId").build()
        source.open(spec)
        try {
            context.contentResolver.openOutputStream(file.uri)?.use { output ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val count = source.read(buffer, 0, buffer.size)
                    if (count == -1) break
                    output.write(buffer, 0, count)
                }
            } ?: error("Could not open the selected folder")
        } finally {
            source.close()
        }
    }

    fun clearExportedDownloads(context: Context, folderUris: Set<String>) {
        folderUris.forEach { rawUri ->
            DocumentFile.fromTreeUri(context, Uri.parse(rawUri))?.listFiles()
                ?.filter { it.name?.startsWith("Mero-") == true }
                ?.forEach { runCatching { it.delete() } }
        }
    }

    /**
     * Every media item sets its own key (the song id), so this is the fallback.
     * The host is only the video id for `mero://`; for anything else it is the
     * server's name, and falling back to it put every episode of a podcast
     * under one cache entry — each would have played the last one's bytes.
     */
    val keyFactory = CacheKeyFactory { spec ->
        spec.key ?: if (spec.uri.scheme == "mero") {
            spec.uri.host ?: spec.uri.toString()
        } else {
            spec.uri.toString()
        }
    }

    fun isWarm(videoId: String): Boolean =
        instance?.isCached(videoId, 0, WARM_BYTES) == true

    /**
     * Pulls the opening of a track into the cache so pressing next plays it
     * immediately. Blocking — call it from a background dispatcher.
     */
    fun warm(factory: CacheDataSource.Factory, videoId: String) {
        // Only YouTube tracks: this builds a mero:// address, and a podcast
        // episode or phone file has none.
        if (!com.mero.domain.isYouTubeId(videoId) || isWarm(videoId)) return
        val spec = DataSpec.Builder()
            .setUri("mero://$videoId")
            .setLength(WARM_BYTES)
            .build()
        CacheWriter(factory.createDataSource(), spec, null, null).cache()
    }

    private fun safeName(value: String): String = value
        .replace(Regex("[^A-Za-z0-9 ._-]"), "_")
        .trim()
        .take(80)
        .ifBlank { "track" }
}
