package com.mero.data

import com.mero.playback.EqBand
import com.mero.playback.EqDesign
import com.mero.playback.defaultBands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EqPresetsTest {

    private fun at(name: String, freq: Double) =
        EqDesign.responseDb(EqDesign.filtersOf(EqPresets.bands(name)), freq)

    @Test
    fun `there are five presets, flat first`() {
        assertEquals(listOf("Flat", "Bass", "Vocal", "Treble", "Rock"), EqPresets.presets.map { it.name })
        assertEquals(defaultBands(), EqPresets.bands("Flat"))
    }

    /** A short list would leave the top bands at zero; a value past the range would be clamped on the next launch. */
    @Test
    fun `every preset sets all ten bands within their range`() {
        EqPresets.presets.forEach { preset ->
            assertEquals(preset.name, defaultBands().size, preset.gains.size)
            assertTrue(preset.name, preset.gains.all { it in EqBand.MIN_GAIN_DB..EqBand.MAX_GAIN_DB })
        }
    }

    @Test
    fun `each preset does what its name says`() {
        assertTrue(at("Bass", 62.0) > 3.0)
        assertEquals(0.0, at("Bass", 4_000.0), 0.5)
        assertTrue(at("Vocal", 1_500.0) > 3.0)
        assertTrue(at("Vocal", 90.0) < -2.0)
        assertTrue(at("Treble", 8_000.0) > 3.0)
        assertEquals(0.0, at("Treble", 100.0), 0.5)
        assertTrue(at("Rock", 62.0) > 3.0 && at("Rock", 8_000.0) > 3.0 && at("Rock", 1_000.0) < 1.0)
    }
}
