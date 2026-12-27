package com.mero.playback

import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MediaCacheTest {
    @get:Rule val folder = TemporaryFolder()

    /** Indexed by a file: Robolectric's database only works on the thread that opened it, and a cache has two. */
    private fun cache(name: String) = SimpleCache(folder.newFolder(name), NoOpCacheEvictor(), null, null, false, true)
    private val downloads by lazy { cache("downloads") }
    private val streamed by lazy { cache("streamed") }

    @After fun close() { downloads.release(); streamed.release() }

    private fun bytes(n: Int, of: Int) = ByteArray(n) { of.toByte() }
    private fun from(audio: ByteArray) = DataSource.Factory { ByteArrayDataSource(audio) }

    private fun play(audio: ByteArray, id: String): ByteArray {
        val source = MediaCache.reading(downloads, streamed, from(audio)).createDataSource()
        source.open(DataSpec.Builder().setUri("mero://$id").setKey(id).build())
        val out = ByteArray(audio.size)
        var n = 0
        while (n < out.size) { val r = source.read(out, n, out.size - n); if (r < 0) break; n += r }
        source.close()
        return out.copyOf(n)
    }

    private fun download(audio: ByteArray, id: String) = MediaCache.download(
        CacheDataSource.Factory().setCache(downloads).setCacheKeyFactory(MediaCache.keyFactory).setUpstreamDataSourceFactory(from(audio)), id,
    ) {}

    @Test
    fun `a song that is only streamed is never kept as a download`() {
        assertArrayEquals(bytes(5_000, 1), play(bytes(5_000, 1), "streamed"))
        assertTrue(streamed.getCachedSpans("streamed").isNotEmpty())
        assertTrue(downloads.getCachedSpans("streamed").isEmpty())

        // a bad piece can therefore be dropped, and the song heard whole again
        streamed.removeResource("streamed")
        assertArrayEquals(bytes(9_000, 2), play(bytes(9_000, 2), "streamed"))
    }

    @Test
    fun `a download plays from its own copy, and strays are cleared without touching it`() {
        download(bytes(4_000, 3), "kept")
        download(bytes(4_000, 4), "stray")
        MediaCache.clearStrays(downloads, keep = setOf("kept"))
        assertEquals(setOf("kept"), downloads.keys.toSet())
        assertArrayEquals(bytes(4_000, 3), play(bytes(4_000, 9), "kept"))
    }

    @Test
    fun `a download begun again does not build on an old piece`() {
        download(bytes(1_000, 5), "again")
        download(bytes(4_000, 6), "again")
        assertArrayEquals(bytes(4_000, 6), play(bytes(4_000, 9), "again"))
    }
}
