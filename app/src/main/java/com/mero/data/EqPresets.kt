package com.mero.data

import com.mero.playback.EqBand
import com.mero.playback.EqDesign
import com.mero.playback.defaultBands

/**
 * The built-in presets, the same names and numbers as the computer (Equalizer.tsx and equalizer.rs; a test holds
 * them together). Gains are listed from 31 Hz up to 16 kHz.
 *
 * The first eleven are the computer's. The last four each answer one thing that is well established:
 *  - Loudness: at low volume the ear hears bass and treble less than the middle (equal-loudness contours).
 *  - Small speaker: a phone speaker cannot play the lowest octave, so boosting it only costs volume.
 *  - Clearer: mud sits around 200 to 400 Hz, presence around 2 to 5 kHz.
 *  - Softer treble: harshness and hissing "s" sounds sit around 5 to 8 kHz.
 */
object EqPresets {

    data class Preset(val name: String, val about: String, val gains: List<Float>)

    /** What a new listener hears. */
    const val DEFAULT = "Default"

    private fun preset(name: String, about: String, vararg gains: Int) = Preset(name, about, gains.map(Int::toFloat))

    val presets = listOf(
        preset("Default", "Voices forward, rumble and hiss held back", -4, -3, -1, 2, 5, 6, 4, 1, -2, -3),
        preset("Flat", "As recorded", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
        preset("Extended", "A little more at both ends", 4, 2, 0, 0, 0, 0, 0, 1, 2, 4),
        preset("Bass Boost", "Much more low end", 9, 8, 6, 3, 0, 0, 0, 1, 2, 2),
        preset("Less Bass", "For boomy speakers and earbuds", -8, -7, -5, -2, 0, 0, 0, 0, 0, 0),
        preset("Vocal", "Singers out in front", -3, -2, 0, 2, 5, 6, 4, 2, 0, -1),
        preset("Rock", "Big drums and guitars", 5, 4, 2, -1, -2, 0, 3, 5, 5, 4),
        preset("Electronic", "Deep bass, sharp top", 7, 6, 2, 0, -2, 1, 2, 4, 6, 6),
        preset("Acoustic", "Warm strings and voice", 2, 3, 3, 2, 1, 2, 3, 4, 3, 2),
        preset("Dance", "Punchy and bright", 6, 5, 2, 1, -1, 1, 3, 5, 5, 4),
        preset("Night", "Gentle ends, for late listening", -2, -1, 0, 2, 3, 3, 2, 0, -2, -3),
        preset("Loudness", "Fills out the sound at low volume", 6, 4, 2, 0, -1, -1, 0, 1, 3, 4),
        preset("Small speaker", "For the phone's own speaker", -6, -4, 1, 3, 1, 0, 0, -2, 0, 1),
        preset("Clearer", "Lifts the mud off", 0, 0, -1, -3, -2, 0, 1, 2, 1, 0),
        preset("Softer treble", "Less harsh, fewer hissing sounds", 0, 0, 0, 0, 0, 0, -1, -3, -3, -1),
    )

    /** The preset as this equalizer's ten bands. */
    fun bands(name: String): List<EqBand> {
        val gains = presets.first { it.name == name }.gains
        return defaultBands().mapIndexed { index, band -> band.copy(gainDb = gains[index]) }
    }

    /** The preamp slider (0 to 1 for -12 to +12 dB) for [DEFAULT]: the middle, since it is never turned down. */
    fun startingPreamp(): Float = ((EqDesign.autoPreampDb(bands(DEFAULT)) + 12) / 24).toFloat()
}
