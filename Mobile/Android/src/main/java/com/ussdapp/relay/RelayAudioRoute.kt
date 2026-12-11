package com.ussdapp.relay

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * Owns the audio route for a relay call: the communication mode, audio focus,
 * and the earpiece/speaker choice.
 *
 * Recording and playback work without this, but on a real phone that leaves
 * the call in the media route at media volume - quiet in the earpiece, and a
 * speaker toggle would do nothing. This is the piece that makes a relay call
 * sound like a phone call rather than a video playing at the wrong volume.
 *
 * The route starts on the earpiece, like a phone call. The call screen offers
 * a Speaker toggle; the choice is not remembered between calls, because a
 * user who forgot they used it would be surprised by a loud next call.
 */
class RelayAudioRoute(context: Context) {
    private val manager = context.applicationContext
        .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var focus: AudioFocusRequest? = null
    private var active = false

    val speakerOn: Boolean
        @Suppress("DEPRECATION")
        get() = manager?.isSpeakerphoneOn == true

    fun start() {
        val audio = manager ?: return
        if (active) return
        active = true
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAcceptsDelayedFocusGain(false)
                    .build()
                focus = request
                audio.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                audio.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
            }
        }
        // The mode is what routes playback to the earpiece/speaker instead of
        // the media stream, and what makes echo cancellation available to the
        // VOICE_COMMUNICATION capture source.
        runCatching { audio.mode = AudioManager.MODE_IN_COMMUNICATION }
        setSpeaker(false)
    }

    fun setSpeaker(on: Boolean) {
        val audio = manager ?: return
        @Suppress("DEPRECATION")
        runCatching { audio.isSpeakerphoneOn = on }
    }

    fun stop() {
        val audio = manager ?: return
        if (!active) return
        active = false
        setSpeaker(false)
        runCatching { audio.mode = AudioManager.MODE_NORMAL }
        val request = focus
        focus = null
        if (request != null) {
            runCatching { audio.abandonAudioFocusRequest(request) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { audio.abandonAudioFocus(null) }
        }
    }
}
