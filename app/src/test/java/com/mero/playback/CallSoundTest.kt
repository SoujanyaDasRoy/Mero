package com.mero.playback

import android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
import android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
import android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
import android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallSoundTest {
    private val phone = setOf(TYPE_BUILTIN_EARPIECE, TYPE_BUILTIN_SPEAKER)

    @Test fun `earphones - lower, and left where it plays`() {
        for (type in listOf(TYPE_WIRED_HEADSET, TYPE_BLUETOOTH_A2DP)) {
            assertEquals(CallSound(CALL_VOLUME, toEarpiece = false), callSound(phone + type, onSpeaker = false))
        }
    }

    @Test fun `phone at the ear - lower, from the earpiece and not out loud`() =
        assertEquals(CallSound(CALL_VOLUME, toEarpiece = true), callSound(phone, onSpeaker = false))

    @Test fun `call on speaker - barely there, the microphone is listening`() {
        assertEquals(CallSound(SPEAKER_VOLUME, toEarpiece = false), callSound(phone, onSpeaker = true))
        assertTrue(SPEAKER_VOLUME < CALL_VOLUME && CALL_VOLUME < 1f)
    }

    @Test fun `no earpiece to use, as on a tablet - counts as the speaker`() =
        assertEquals(CallSound(SPEAKER_VOLUME, toEarpiece = false), callSound(setOf(TYPE_BUILTIN_SPEAKER), onSpeaker = false))
}
