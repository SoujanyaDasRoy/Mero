package com.mero.data

import android.content.Context
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.zionhuang.innertube.YouTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "MeroStream"

/** A playable stream plus the headers required to actually fetch it. */
data class ResolvedStream(
    val url: String,
    val headers: Map<String, String>,
    val bitrateKbps: Int,
    val codec: String,
    /** Which track this is, so the UI never labels one song with another's format. */
    val videoId: String = "",
) {
    /** e.g. "Opus · 160 kbps" — shown in Now Playing. */
    val label: String get() = "$codec · $bitrateKbps kbps"
}

fun interface PlayerApi {
    suspend fun formatsFor(videoId: String): List<AudioFormat>
}

class StreamRepository(private val api: PlayerApi) {

    @Volatile
    var codecPreference: CodecPreference = CodecPreference.OPUS
        private set

    private val _lastResolved = MutableStateFlow<ResolvedStream?>(null)

    /** What the currently playing track actually resolved to, for the UI. */
    val lastResolved: StateFlow<ResolvedStream?> = _lastResolved.asStateFlow()

    private class Cached(val stream: ResolvedStream, val atMs: Long)

    /**
     * In-memory only, and deliberately so: resolving costs a yt-dlp subprocess
     * (seconds), so replaying a track in the same session shouldn't pay it
     * twice. Nothing is written to disk, and entries expire well inside the
     * ~6h URL lifetime — CLAUDE.md constraint 2 still holds.
     */
    private val cache = ConcurrentHashMap<String, Cached>()

    /** One song being looked up: how many are waiting for it, and whether it is only a guess at what comes next. */
    private class Work(val stream: Deferred<ResolvedStream>, var guess: Boolean) {
        var waiting = 0
    }

    /** Lookups under way, by key, so concurrent callers share one. Guarded by itself. */
    private val running = HashMap<String, Work>()

    /** Outlives any single caller, so one giving up doesn't cancel the rest. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Never cache or persist the result — the URL expires in roughly six hours.
     * Callers resolve fresh at playback-open time. See CLAUDE.md constraint 2
     * and playback/StreamResolver.kt.
     */
    suspend fun resolve(
        videoId: String,
        quality: Quality = Quality.HIGH,
        codec: CodecPreference = codecPreference,
        forUi: Boolean = true,
    ): ResolvedStream {
        val key = "$videoId:${quality.name}:${codec.name}"
        cached(key)?.let {
            if (forUi) _lastResolved.value = it
            return it
        }

        val stream = share(key, videoId, quality, codec, guess = !forUi)
        if (forUi) _lastResolved.value = stream
        return stream
    }

    /**
     * One lookup per key, however many callers ask for it.
     *
     * Without this, N concurrent requests for the same track each miss the
     * cache (which is only written on completion) and each spawn their own
     * yt-dlp subprocess. Observed on device: the same videoId extracted three
     * times concurrently, 39s / 41s / 43s, where one alone takes about eight.
     *
     * The work runs in the repository's own scope, so one caller giving up does
     * not end it for the others. When the last one gives up it is stopped, and
     * a guess is stopped as soon as another song is really asked for: only one
     * yt-dlp runs at a time, and a song someone tapped used to wait up to 45 s
     * behind one they had skipped, or one nobody had asked for.
     */
    private suspend fun share(
        key: String,
        videoId: String,
        quality: Quality,
        codec: CodecPreference,
        guess: Boolean,
    ): ResolvedStream {
        val work = synchronized(running) {
            if (!guess) running.filter { it.key != key && it.value.guess }.forEach { (other, it) ->
                it.stream.cancel()
                running.remove(other)
            }
            val work = running[key]?.takeIf { it.stream.isActive }
                ?: Work(scope.async { lookUp(key, videoId, quality, codec) }, guess).also { running[key] = it }
            if (!guess) work.guess = false
            work.waiting++
            work
        }
        try {
            return work.stream.await()
        } finally {
            synchronized(running) {
                if (--work.waiting == 0) {
                    work.stream.cancel()
                    running.remove(key, work)
                }
            }
        }
    }

    private suspend fun lookUp(key: String, videoId: String, quality: Quality, codec: CodecPreference): ResolvedStream {
        val formats = withTimeout(EXTRACT_TIMEOUT_MS) { api.formatsFor(videoId) }
        val chosen = selectAudioFormat(formats, quality, codec) ?: error("No playable audio format for $videoId")
        return ResolvedStream(
            url = chosen.url,
            headers = chosen.headers,
            bitrateKbps = chosen.bitrate / 1000,
            codec = chosen.codecLabel(),
            videoId = videoId,
        ).also { cache[key] = Cached(it, System.currentTimeMillis()) }
    }

    /**
     * Warms a track's URL so a later tap plays from memory.
     *
     * Speculative, and treated as such: if a lookup is already running it gives
     * up rather than adding to it, and it is dropped when a song is really asked
     * for (see [share]). A guess about what might be played next must never
     * delay the track someone actually pressed.
     */
    suspend fun prefetch(videoId: String, quality: Quality = Quality.HIGH) {
        // Podcast episodes and phone files have nothing to extract. Guarded
        // here rather than at each caller, of which there are five.
        if (!com.mero.domain.isYouTubeId(videoId)) return
        val key = "$videoId:${quality.name}:${codecPreference.name}"
        if (cached(key) != null) return
        if (synchronized(running) { running.isNotEmpty() }) return
        runCatchingCancellable {
            resolve(videoId, quality, codec = codecPreference, forUi = false)
        }.onFailure { Log.w(TAG, "prefetch of $videoId skipped: ${it.message}") }
    }

    fun setCodecPreference(value: CodecPreference) {
        codecPreference = value
    }

    /** Drops a possibly expired CDN URL so the next play resolves a fresh one. */
    fun invalidate(videoId: String) {
        cache.keys.removeIf { it.startsWith("$videoId:") }
    }

    private fun cached(key: String): ResolvedStream? {
        val hit = cache[key] ?: return null
        if (System.currentTimeMillis() - hit.atMs >= URL_TTL_MS) {
            cache.remove(key)
            return null
        }
        if (isUrlExpired(hit.stream.url)) {
            Log.i(TAG, "Cached stream URL for $key is expired via expire query parameter")
            cache.remove(key)
            return null
        }
        return hit.stream
    }

    private companion object {
        /** Comfortably inside YouTube's ~6h signed-URL lifetime. */
        const val URL_TTL_MS = 5L * 60 * 60 * 1000

        /**
         * Generous — a cold extraction on a slow phone is genuinely ~20s — but
         * finite. Past this, failing is better than a spinner that never ends.
         */
        const val EXTRACT_TIMEOUT_MS = 45_000L
    }
}

/**
 * Checks whether a YouTube CDN signed URL is expired or close to expiring
 * based on its `expire` query parameter timestamp (unix epoch seconds).
 */
fun isUrlExpired(
    url: String,
    thresholdSec: Long = 120,
    nowSec: Long = System.currentTimeMillis() / 1000,
): Boolean {
    val match = Regex("[?&]expire=(\\d+)").find(url) ?: return false
    val expireSec = match.groupValues[1].toLongOrNull() ?: return false
    return nowSec >= (expireSec - thresholdSec)
}

/**
 * Tries [primary] and falls back to [fallback] when it cannot produce a
 * playable result.
 *
 * There was a wrapper like this before and it made playback worse, so the
 * difference matters. That one treated "the primary returned some formats" as
 * success. Its primary was the anonymous `/player` with a client YouTube
 * throttles, so it returned formats enthusiastically and the URLs died a
 * minute into every track — while the fallback, which worked, was never
 * reached because nothing had thrown.
 *
 * The fix is not in this class. It is that a primary must not report success
 * until it has checked its own output is usable; see
 * [VisionOsPlayerApi.formatsFor], which fetches the tail of the file before
 * returning. This wrapper only has to route the failure.
 */
class FallbackPlayerApi(
    private val primary: PlayerApi,
    private val fallback: PlayerApi,
) : PlayerApi {
    override suspend fun formatsFor(videoId: String): List<AudioFormat> {
        val started = System.currentTimeMillis()
        return runCatchingCancellable { primary.formatsFor(videoId) }
            .onSuccess {
                Log.i(TAG, "resolved $videoId via fast path in ${System.currentTimeMillis() - started}ms")
            }
            .getOrElse { error ->
                Log.w(TAG, "fast path unusable for $videoId (${error.message}); using yt-dlp")
                fallback.formatsFor(videoId)
            }
    }
}

/**
 * Escape hatch: resolves stream formats via an embedded yt-dlp instead of
 * innertube's /player. yt-dlp actively maintains PO token generation, which is
 * exactly what's missing upstream — see [InnerTubePlayerApi]'s note.
 *
 * `format_id` on YouTube's adaptive formats is the itag as a string (e.g.
 * "251"), so [selectAudioFormat]'s itag-based quality selection works unchanged
 * against yt-dlp's output.
 *
 * Per-format `http_headers` are carried through deliberately: YouTube's CDN
 * answers 403 if the media request doesn't present the same User-Agent the
 * extraction used.
 */
class YtDlpPlayerApi(private val appContext: Context) : PlayerApi {

    private val prepared = AtomicBoolean(false)

    /**
     * Unpacks the bundled Python runtime and pulls a current yt-dlp binary.
     *
     * Called once from MeroApplication on a background thread — deliberately
     * NOT from [formatsFor]. Extraction runs on ExoPlayer's loading thread via
     * runBlocking, so doing a network download here would stall the very first
     * play until it timed out. Keeping it off the playback path is the whole
     * fix: by the time anything is played, the runtime is already warm.
     *
     * Best effort. If the update fails (offline, GitHub unreachable) the
     * bundled binary is still there and extraction proceeds with it.
     */
    suspend fun prepare() = withContext(Dispatchers.IO) {
        if (!prepared.compareAndSet(false, true)) return@withContext
        runCatchingCancellable { YoutubeDL.init(appContext) }
            .onFailure { Log.e(TAG, "yt-dlp init failed", it) }

        val prefs = appContext.getSharedPreferences("ytdlp", Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_UPDATE, 0L)
        if (System.currentTimeMillis() - last < UPDATE_INTERVAL_MS) return@withContext

        // Not housekeeping — the difference between playing and not.
        //
        // A stale yt-dlp does not fail loudly. It extracts fine and returns
        // URLs that look normal, but YouTube serves those a hard cap of about
        // one megabyte: verified against a live URL, `Range: bytes=0-1000000`
        // returns 206 and every range ending past that returns 403, at any
        // start offset. So a track begins and then dies, or 403s outright.
        // Only the current yt-dlp negotiates a client that gets uncapped URLs.
        //
        // This once wrote the timestamp on first launch *without* updating, to
        // keep a 15MB download off the first play. That optimisation traded a
        // working app for a fast one: a fresh install ran the stale bundled
        // binary for at least a day.
        //
        // Held under [binaryLock], so an extraction can never read a
        // half-written binary — and a play that arrives mid-update waits for
        // it rather than extracting with the one being replaced.
        binaryLock.withLock {
            runCatchingCancellable { YoutubeDL.updateYoutubeDL(appContext) }
                .onSuccess {
                    Log.i(TAG, "yt-dlp updated")
                    prefs.edit().putLong(KEY_LAST_UPDATE, System.currentTimeMillis()).apply()
                }
                .onFailure { Log.w(TAG, "yt-dlp update failed, using bundled binary: ${it.message}") }
        }
    }

    /** Serialises binary replacement against the extractions that read it. */
    private val binaryLock = Mutex()

    private companion object {
        const val KEY_LAST_UPDATE = "last_update_ms"
        const val UPDATE_INTERVAL_MS = 24L * 60 * 60 * 1000
    }

    override suspend fun formatsFor(videoId: String): List<AudioFormat> = withContext(Dispatchers.IO) {
        // Idempotent and cheap once prepare() has run; still called as a guard
        // in case a play somehow beats startup.
        YoutubeDL.init(appContext)

        val started = System.currentTimeMillis()
        val request = YoutubeDLRequest("https://www.youtube.com/watch?v=$videoId")
        // yt-dlp writes advisories (e.g. "your version is older than 90 days")
        // to stderr, and the wrapper turns any stderr into an exception.
        request.addOption("--no-warnings")
        request.addOption("--quiet")
        // Skip HLS, DASH and translated subs manifests to avoid extra HTTP round-trips
        // to YouTube servers during stream extraction.
        request.addOption("--extractor-args", "youtube:skip=hls,dash,translated_subs")
        // Nothing here needs the video half of the manifest, the rest of a
        // playlist, or a second guess at a format that already failed.
        request.addOption("--no-playlist")
        request.addOption("--no-check-formats")
        // Restrict format extraction to audio formats only. On long streams/videos (>3h),
        // fetching all video formats generates massive manifests that cause timeouts.
        request.addOption("-f", "ba/ba*")
        request.addOption("--socket-timeout", "10")
        request.addOption("--extractor-retries", "1")
        // runInterruptible, not a bare call: getInfo blocks on a subprocess,
        // and a plain blocking call ignores coroutine cancellation entirely —
        // which would make resolve()'s timeout decorative. Interrupting the
        // thread makes Process.waitFor throw, so the timeout is real.
        val info = binaryLock.withLock { runInterruptible { YoutubeDL.getInfo(request) } }
        Log.i(TAG, "extracted $videoId in ${System.currentTimeMillis() - started}ms")
        val fallbackHeaders = info.httpHeaders.orEmpty()
        val audio = info.formats.orEmpty().mapNotNull { format ->
            val url = format.url ?: return@mapNotNull null
            // Exclude HLS/DASH manifest URLs that ProgressiveMediaSource cannot parse.
            val isManifest = url.contains(".m3u8", ignoreCase = true) ||
                url.contains(".mpd", ignoreCase = true) ||
                url.contains("/manifest/hls", ignoreCase = true) ||
                url.contains("/manifest/dash", ignoreCase = true) ||
                format.ext.equals("m3u8", ignoreCase = true) ||
                format.ext.equals("mpd", ignoreCase = true) ||
                format.formatId.orEmpty().contains("hls", ignoreCase = true)
            if (isManifest) return@mapNotNull null

            // Leading digits, not a strict Int parse: some clients label the
            // same itag "251-drc" or similar, and requiring a pure number threw
            // every audio format away and left nothing playable.
            val itag = format.formatId.orEmpty().takeWhile(Char::isDigit).toIntOrNull() ?: 0
            val isAudioOnly = format.vcodec == "none" && !format.acodec.isNullOrBlank() &&
                format.acodec != "none"
            if (!isAudioOnly) return@mapNotNull null
            AudioFormat(
                itag = itag,
                url = url,
                mimeType = "audio/${format.ext ?: "webm"}",
                bitrate = format.abr * 1000,
                headers = format.httpHeaders ?: fallbackHeaders,
            )
        }
        Log.i(TAG, "audio formats for $videoId: " +
            audio.joinToString { "${it.itag}/${it.mimeType}/${it.bitrate / 1000}k" })
        if (audio.isEmpty()) {
            Log.w(
                TAG,
                "no audio-only formats for $videoId; saw " +
                    info.formats.orEmpty().joinToString { "${it.formatId}/${it.acodec}/${it.vcodec}" },
            )
        }
        audio
    }
}
