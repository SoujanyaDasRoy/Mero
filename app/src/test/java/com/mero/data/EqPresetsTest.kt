package com.mero.data

import com.mero.playback.EqBand
import com.mero.playback.EqDesign
import com.mero.playback.defaultBands
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EqPresetsTest {

    private fun at(name: String, freq: Double) =
        EqDesign.responseDb(EqDesign.filtersOf(EqPresets.bands(name)), freq)

    @Test
    fun `a new listener starts on Default, which is never turned down`() {
        assertEquals("Default", EqPresets.DEFAULT)
        assertEquals("Default", EqPresets.presets.first().name)
        assertEquals(0.0, EqDesign.autoPreampDb(EqPresets.bands("Default")), 0.0)
        assertEquals(0.5f, EqPresets.startingPreamp())
    }

    /** A short list would leave the top bands at zero; a value past the range would be clamped on the next launch. */
    @Test
    fun `every preset sets all ten bands within their range and says what it is for`() {
        EqPresets.presets.forEach { preset ->
            assertEquals(preset.name, defaultBands().size, preset.gains.size)
            assertTrue(preset.name, preset.gains.all { it in EqBand.MIN_GAIN_DB..EqBand.MAX_GAIN_DB })
            assertTrue(preset.name, preset.about.isNotBlank())
        }
        assertEquals(defaultBands(), EqPresets.bands("Flat"))
    }

    @Test
    fun `each preset does what its name says`() {
        assertTrue(at("Default", 2_000.0) > 5.0 && at("Default", 40.0) < -3.0 && at("Default", 14_000.0) < -2.0)
        assertTrue(at("Bass Boost", 62.0) > 6.0)
        assertTrue(at("Less Bass", 62.0) < -6.0)
        assertTrue(at("Vocal", 2_000.0) > 4.0)
        assertTrue(at("Loudness", 40.0) > 4.0 && at("Loudness", 14_000.0) > 2.5 && at("Loudness", 1_000.0) < 1.0)
        // A small speaker cannot play the lowest octave: that is cut, and the octave it can play is lifted.
        assertTrue(at("Small speaker", 40.0) < -4.0 && at("Small speaker", 250.0) > 2.0)
        assertTrue(at("Clearer", 250.0) < -2.0 && at("Clearer", 4_000.0) > 1.0)
        assertTrue(at("Softer treble", 6_000.0) < -2.0)
        assertEquals(0.0, at("Softer treble", 100.0), 0.5)
    }

    /** The computer keeps its own copy of the list, twice: the screen and the audio core. */
    @Test
    fun `the computer has the same presets with the same numbers`() {
        val phone = EqPresets.presets.map { it.name to it.gains.map(Float::toInt) }
        fun listed(path: String, open: String, close: String) =
            Regex(Regex.escape(open) + """"([^"]+)", \[([-\d, ]+)]""" + Regex.escape(close)).findAll(File(path).readText())
                .map { m -> m.groupValues[1] to m.groupValues[2].split(",").map { it.trim().toInt() } }
                .toList()
        assertEquals(phone, listed("../windows-tauri/src/Equalizer.tsx", "[", "]"))
        assertEquals(phone, listed("../windows-tauri/core/src/playback/equalizer.rs", "(", ")"))
    }
}
