package com.mero.playback

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer

/** Checks in a row, a second apart, without a call before the audio is shared the usual way again. */
private const val CALM_CHECKS = 3

/** How loud Mero is under a call, of its usual 1: the voice has to stay easy to follow. */
internal const val CALL_VOLUME = 0.25f

/** The same with the call on the loudspeaker, where the microphone hears the music too. */
internal const val SPEAKER_VOLUME = 0.06f

internal data class CallSound(val volume: Float, val toEarpiece: Boolean)

private val EARPHONES = setOf(
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_HEARING_AID,
)

/**
 * How the music sounds during a call, so that the other person does not hear it: [outputs] are the types of the
 * connected [AudioDeviceInfo]s. Left alone, Android plays music out loud even with the phone held to the ear.
 *
 * ponytail: an app cannot take its sound out of what the microphone picks up. On speaker this is only very quiet and
 * the phone's echo canceller does the rest; if that is not enough, the way up is to not play on speaker at all.
 */
internal fun callSound(outputs: Set<Int>, onSpeaker: Boolean): CallSound = when {
    !onSpeaker && outputs.any { it in EARPHONES } -> CallSound(CALL_VOLUME, toEarpiece = false)
    !onSpeaker && AudioDeviceInfo.TYPE_BUILTIN_EARPIECE in outputs -> CallSound(CALL_VOLUME, toEarpiece = true)
    else -> CallSound(SPEAKER_VOLUME, toEarpiece = false)
}

/**
 * Lets the play button work during a call.
 *
 * A call holds Android's audio focus and Android refuses it to everyone else, so ExoPlayer, which only plays while it
 * has focus, stayed paused however often play was pressed. Pressing play during a call (a phone call, WhatsApp, Discord)
 * is the person saying they want both, so from then on Mero plays without asking, quietly (see [callSound]), and asks
 * again, at its usual volume, once the call is over.
 *
 * Focus is only half of it: when the phone rings, Android also mutes every music track that exists, until the call is
 * over. Playing on with that track moves the song along in silence, so play during a call starts a new track.
 *
 * A call coming in still pauses the music first: nobody wants to answer the phone over a song.
 */
class PlayThroughCalls(context: Context, private val player: ExoPlayer, private val attributes: AudioAttributes) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var calm = 0

    private val tick = object : Runnable {
        override fun run() {
            calm = if (inCall()) 0 else calm + 1
            if (calm == 0) quieten() // again each second: the speaker or earphones can change during the call
            // Not at once: the call can still hold the focus for a moment, and asking then would pause the music.
            if (calm < CALM_CHECKS) handler.postDelayed(this, 1_000) else backToNormal()
        }
    }

    /** Call just before any play the person asked for. */
    fun beforePlay() {
        if (!inCall() || player.isPlaying) return
        // ExoPlayer makes a new track when its attributes change. The content type changes nothing one can hear.
        val other = if (player.audioAttributes.contentType == C.AUDIO_CONTENT_TYPE_MUSIC) C.AUDIO_CONTENT_TYPE_UNKNOWN else C.AUDIO_CONTENT_TYPE_MUSIC
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(other).build(), false)
        quieten()
        calm = 0
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 1_000)
    }

    private fun quieten() {
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val sound = callSound(outputs.map { it.type }.toSet(), onSpeaker())
        player.setPreferredAudioDevice(outputs.firstOrNull { sound.toEarpiece && it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE })
        player.volume = sound.volume
    }

    private fun backToNormal() {
        player.setPreferredAudioDevice(null)
        player.volume = 1f
        player.setAudioAttributes(attributes, true)
    }

    private fun onSpeaker(): Boolean =
        if (Build.VERSION.SDK_INT >= 31) audio.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        else @Suppress("DEPRECATION") audio.isSpeakerphoneOn

    fun release() = handler.removeCallbacks(tick)

    private fun inCall() = audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION
}
