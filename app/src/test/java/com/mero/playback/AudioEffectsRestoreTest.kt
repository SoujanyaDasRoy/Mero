package com.mero.playback

import com.mero.data.EqPresets
import com.mero.data.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What was chosen on the equalizer screen has to apply without the screen ever being opened again. */
@Config(sdk = [34], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class AudioEffectsRestoreTest {

    @Test
    fun `saved equalizer settings come back`() {
        val settings = SettingsStore(RuntimeEnvironment.getApplication(), "restore-test")
        val bands = defaultBands().mapIndexed { i, b -> if (i == 0) b.copy(gainDb = 6f) else b }
        settings.putBoolean(SettingsStore.EQ_ENABLED, false)
        settings.putToggle("norm", true)
        settings.putToggle("silence", true)
        settings.putFloat("crossfeed", 0.4f)
        settings.putString(SettingsStore.bandsKey("speaker"), encodeBands(bands))
        settings.putFloat(SettingsStore.preampKey("speaker"), 0.25f)

        val effects = AudioEffects()
        effects.restore(settings, "speaker")

        assertFalse(effects.enabled)
        assertTrue(effects.normalization)
        assertTrue(effects.skipSilence.value)
        assertEquals(0.4f, effects.crossfeed)
        assertEquals(bands, effects.bands)
        assertEquals(0.25f, effects.preamp)

        // Another output has its own curve, and one with nothing saved starts on the default preset.
        effects.loadRoute(settings, "headphones")
        assertEquals(EqPresets.bands(EqPresets.DEFAULT), effects.bands)
        assertEquals(EqPresets.startingPreamp(), effects.preamp)
    }
}
