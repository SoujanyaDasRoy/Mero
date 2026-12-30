package com.mero.playback

import com.mero.data.EqPresets
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

enum class FilterKind { Peak, LowShelf, HighShelf }

/** One filter of an imported profile (AutoEq, Equalizer APO). */
data class EqFilter(val kind: FilterKind, val freq: Double, val gainDb: Double, val q: Double)

/** An imported profile: its own preamp if given, and filters or a graphic curve (frequency to dB). */
data class EqProfile(val preampDb: Double?, val filters: List<EqFilter>, val graphic: List<Pair<Double, Double>>)

/**
 * "Every preset plays at the same loudness" and "import a headphone profile": a loudness-weighted level match for the
 * preamp, AutoEq / Equalizer APO parsing, and fitting any curve onto the equalizer's bands. Same maths as the Windows
 * app (EqDesign.cs), same tests.
 */
object EqDesign {
    private const val SAMPLE_RATE = 48_000

    /** Third-octave points from 20 Hz to 20 kHz. */
    val grid: List<Double> = (0..30).map { 20.0 * 2.0.pow(it / 3.0) }

    private fun coefficients(f: EqFilter): BiquadCoefficients {
        if (f.kind == FilterKind.Peak) return peakingEq(f.freq.toFloat(), f.gainDb.toFloat(), f.q.toFloat(), SAMPLE_RATE)
        val a = 10.0.pow(f.gainDb / 40.0)
        val w0 = 2 * PI * f.freq / SAMPLE_RATE
        val c = cos(w0)
        val alpha = sin(w0) / (2 * f.q)
        val s = 2 * sqrt(a) * alpha
        val (b0, b1, b2, a0, a1, a2) = if (f.kind == FilterKind.LowShelf) {
            Six(a * ((a + 1) - (a - 1) * c + s), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - s),
                (a + 1) + (a - 1) * c + s, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - s)
        } else {
            Six(a * ((a + 1) + (a - 1) * c + s), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - s),
                (a + 1) - (a - 1) * c + s, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - s)
        }
        return BiquadCoefficients(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    private data class Six(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double)

    fun responseDb(filters: List<EqFilter>, freq: Double): Double =
        cascadeMagnitudeDb(filters.map(::coefficients), freq, SAMPLE_RATE)

    fun filtersOf(bands: List<EqBand>): List<EqFilter> =
        bands.map { EqFilter(FilterKind.Peak, it.frequencyHz.toDouble(), it.gainDb.toDouble(), it.q.toDouble()) }

    /** How much the ear notices each part of the range: full from 100 Hz to 6 kHz, less at the extremes. */
    private fun weight(f: Double): Double = when {
        f < 100 -> 0.4 + 0.6 * ln(f / 20) / ln(5.0)
        f > 6_000 -> max(0.4, 1 - 0.6 * ln(f / 6_000) / ln(20_000 / 6_000.0))
        else -> 1.0
    }

    /**
     * The preamp (dB) that makes these bands about as loud as flat: minus their loudness-weighted average, never more
     * than +6 dB, and keeping the loudest point at or under +6 dB.
     *
     * The default preset is the exception and is never turned down: turning on Mero's own sound must not cost
     * volume. Its peaks are the limiter's job.
     */
    fun autoPreampDb(bands: List<EqBand>): Double {
        if (bands == EqPresets.bands(EqPresets.DEFAULT)) return 0.0
        val filters = filtersOf(bands)
        val resp = grid.map { responseDb(filters, it) }
        val mean = grid.indices.sumOf { weight(grid[it]) * resp[it] } / grid.sumOf(::weight)
        val preamp = min(-mean, 6 - resp.max())
        return round(preamp.coerceIn(-12.0, 6.0) * 10) / 10
    }

    private val filterLine = Regex(
        """Filter\s*\d*\s*:\s*ON\s+(PK|PEQ|LSC|LS|LSQ|HSC|HS|HSQ)\s+Fc\s+([\d.]+)\s*Hz\s+Gain\s+(-?[\d.]+)\s*dB(?:\s+Q\s+([\d.]+))?""",
        RegexOption.IGNORE_CASE,
    )
    private val preampLine = Regex("""Preamp\s*:\s*(-?[\d.]+)\s*dB""", RegexOption.IGNORE_CASE)

    /** Reads AutoEq ParametricEQ / FixedBandEQ / GraphicEQ text or an Equalizer APO config; null when there is no EQ in it. */
    fun parse(text: String): EqProfile? {
        val preamp = preampLine.find(text)?.groupValues?.get(1)?.toDoubleOrNull()
        val filters = filterLine.findAll(text).mapNotNull { m ->
            val kind = when (m.groupValues[1].uppercase()) {
                "LSC", "LS", "LSQ" -> FilterKind.LowShelf
                "HSC", "HS", "HSQ" -> FilterKind.HighShelf
                else -> FilterKind.Peak
            }
            val q = m.groupValues[4].toDoubleOrNull() ?: if (kind == FilterKind.Peak) EqBand.DEFAULT_Q.toDouble() else 0.707
            val freq = m.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
            val gain = m.groupValues[3].toDoubleOrNull() ?: return@mapNotNull null
            EqFilter(kind, freq, gain, q).takeIf { freq > 10 && freq < 24_000 && q > 0 }
        }.toList()
        val graphic = text.indexOf("GraphicEQ:", ignoreCase = true).takeIf { it >= 0 }?.let { start ->
            text.substring(start + 10).lineSequence().first().split(';').mapNotNull { pair ->
                val parts = pair.trim().split(Regex("\\s+"))
                if (parts.size == 2) parts[0].toDoubleOrNull()?.let { f -> parts[1].toDoubleOrNull()?.let { f to it } } else null
            }.sortedBy { it.first }
        }.orEmpty()
        return if (filters.isEmpty() && graphic.isEmpty()) null else EqProfile(preamp, filters, graphic)
    }

    /** The profile's response at [freq] (graphic curves interpolated on a log axis). */
    fun targetDb(p: EqProfile, freq: Double): Double {
        if (p.filters.isNotEmpty()) return responseDb(p.filters, freq)
        val pts = p.graphic
        if (freq <= pts.first().first) return pts.first().second
        if (freq >= pts.last().first) return pts.last().second
        for (i in 1 until pts.size) if (pts[i].first >= freq) {
            val t = ln(freq / pts[i - 1].first) / ln(pts[i].first / pts[i - 1].first)
            return pts[i - 1].second + t * (pts[i].second - pts[i - 1].second)
        }
        return 0.0
    }

    /**
     * The profile as this equalizer's bands. Up to as many plain peaking filters as there are bands are taken exactly
     * (frequency, gain and width all carry over); anything else is fitted onto [bands]' own frequencies and widths.
     */
    fun toBands(p: EqProfile, bands: List<EqBand>): List<EqBand> {
        val peaks = p.filters.filter { it.kind == FilterKind.Peak }
        if (p.filters.isNotEmpty() && peaks.size == p.filters.size && peaks.size <= bands.size) {
            val taken = peaks.sortedBy { it.freq }.map {
                EqBand(it.freq.toFloat().coerceIn(EqBand.MIN_FREQ, EqBand.MAX_FREQ), it.gainDb.toFloat().coerceIn(EqBand.MIN_GAIN_DB, EqBand.MAX_GAIN_DB), it.q.toFloat().coerceIn(EqBand.MIN_Q, EqBand.MAX_Q))
            }
            val spare = bands.filter { b -> taken.none { kotlin.math.abs(ln(it.frequencyHz / b.frequencyHz)) < 0.35 } }.map { it.copy(gainDb = 0f) }
            return (taken + spare).take(bands.size).sortedBy { it.frequencyHz }
        }
        val target = bands.map { targetDb(p, it.frequencyHz.toDouble()) }
        var gains = target.map { it.coerceIn(-12.0, 12.0) }.toMutableList()
        repeat(30) {
            val now = filtersOf(bands.mapIndexed { i, b -> b.copy(gainDb = gains[i].toFloat()) })
            gains = gains.mapIndexed { i, g -> (g + 0.5 * (target[i] - responseDb(now, bands[i].frequencyHz.toDouble()))).coerceIn(-12.0, 12.0) }.toMutableList()
        }
        return bands.mapIndexed { i, b -> b.copy(gainDb = (round(gains[i] * 10) / 10).toFloat()) }
    }
}
