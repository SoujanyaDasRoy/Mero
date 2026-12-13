package com.mero.ui.player

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

private val cache = ConcurrentHashMap<String, Int>()

/**
 * Pulls a background colour out of the cover art so Now Playing takes on the
 * character of whatever is playing.
 *
 * The bitmap is decoded heavily downsampled — we only need an average, not the
 * picture — and results are cached per URL, so this costs almost nothing after
 * the first look at a track.
 */
suspend fun coverAccentColor(url: String?): Color? {
    if (url.isNullOrBlank()) return null
    cache[url]?.let { return Color(it) }

    return withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 5_000
            }
            val bitmap = conn.inputStream.use { stream ->
                BitmapFactory.decodeStream(
                    stream,
                    null,
                    // 1/8 scale is plenty for colour extraction.
                    BitmapFactory.Options().apply { inSampleSize = 8 },
                )
            } ?: return@runCatching null

            val palette = Palette.from(bitmap).clearFilters().generate()
            // The commonest swatch that is actually a colour: near-black and
            // grey areas carry a random hue that must not tint the player.
            val hsv = FloatArray(3)
            val picked = palette.swatches
                .filter { android.graphics.Color.colorToHSV(it.rgb, hsv); hsv[1] > 0.35f && hsv[2] > 0.25f }
                .maxByOrNull { it.population }?.rgb
                ?: palette.dominantSwatch?.rgb
                ?: return@runCatching null

            cache[url] = picked
            Color(picked)
        }.getOrNull()
    }
}

/**
 * Keeps the extracted colour usable as a background: cover art is often far too
 * bright or saturated to sit behind white text.
 */
fun Color.asPlayerBackdrop(): Color {
    // Only the brightness is pinned: the poster's hue has to stay recognisable
    // whether its swatch came out nearly black or nearly white.
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    // A nearly black swatch has no real hue, so it is lifted as grey.
    val saturation = hsv[1] * (hsv[2] / 0.25f).coerceAtMost(1f)
    return Color.hsv(hsv[0], saturation, hsv[2].coerceIn(0.28f, 0.45f))
}

private val vividCache = ConcurrentHashMap<String, Int>()
