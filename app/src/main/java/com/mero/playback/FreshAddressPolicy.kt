package com.mero.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo

/**
 * A stream address belongs to the network it was asked for on. Once the phone moves from Wi-Fi to mobile data, YouTube
 * answers 403 to every address still in memory, the next song's included, and ExoPlayer's own retries only repeat the same
 * one for several seconds. So the address is forgotten and the first retry comes at once, which looks up a new one.
 */
@OptIn(UnstableApi::class)
class FreshAddressPolicy(private val forget: (videoId: String) -> Unit) : DefaultLoadErrorHandlingPolicy() {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        val uri = loadErrorInfo.loadEventInfo.dataSpec.uri
        if (loadErrorInfo.errorCount > 1 || uri.scheme != "mero" || !refused(loadErrorInfo.exception)) {
            return super.getRetryDelayMsFor(loadErrorInfo)
        }
        forget(videoIdFrom(uri))
        return 0
    }
}

@OptIn(UnstableApi::class)
internal fun refused(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().any { it.responseCode == 403 || it.responseCode == 410 }
