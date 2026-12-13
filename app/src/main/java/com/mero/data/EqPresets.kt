package com.mero.data

import com.mero.playback.EqBand
import com.mero.playback.defaultBands

/**
 * The built-in presets: Apple's equalizer presets (Bass Booster, Vocal Booster, Treble Booster, Rock), on the same
 * ten bands Mero has. Taken from eqMac's table (Apache-2.0, AdvancedEqualizerDefaultPresets.swift), which lists them
 * on a slider twice as long as Apple's, so every value here is half of eqMac's.
 *
 * Gains are listed from 31 Hz up to 16 kHz.
 */
object EqPresets {

    data class Preset(val name: String, val about: String, val gains: List<Float>)

    val presets = listOf(
        Preset("Flat", "As recorded", List(10) { 0f }),
        Preset("Bass", "More punch", listOf(5.5f, 4.25f, 3.5f, 2.5f, 1.25f, 0f, 0f, 0f, 0f, 0f)),
        Preset("Vocal", "Clearer voices", listOf(-1.5f, -3f, -3f, 1.5f, 3.75f, 3.75f, 3f, 1.5f, 0f, -1.5f)),
        Preset("Treble", "Brighter and crisper", listOf(0f, 0f, 0f, 0f, 0f, 1.25f, 2.5f, 3.5f, 4.25f, 5.5f)),
        Preset("Rock", "Big drums and guitars", listOf(5f, 4f, 3f, 1.5f, -0.5f, -1f, 0.5f, 2.5f, 3.5f, 4.5f)),
    )

    /** The preset as this equalizer's ten bands. */
    fun bands(name: String): List<EqBand> {
        val gains = presets.first { it.name == name }.gains
        return defaultBands().mapIndexed { index, band -> band.copy(gainDb = gains[index]) }
    }
}
