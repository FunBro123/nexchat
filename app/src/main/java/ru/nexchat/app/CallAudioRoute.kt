package ru.nexchat.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Uses the phone earpiece by default; lets the user switch to speakerphone. Android still arbitrates camera/microphone access.
 */
internal class CallAudioRoute(context: Context) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var previousMode = AudioManager.MODE_NORMAL
    private var previousSpeaker = false
    private var focusRequest: AudioFocusRequest? = null
    private var active = false
    private var loudspeaker = false

    fun start() {
        if (active) return
        active = true
        previousMode = audioManager.mode
        previousSpeaker = audioManager.isSpeakerphoneOn
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { }
            .build()
        focusRequest = request
        audioManager.requestAudioFocus(request)
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isSpeakerphoneOn = loudspeaker
    }

    fun setLoudspeaker(enabled: Boolean) {
        loudspeaker = enabled
        if (active) audioManager.isSpeakerphoneOn = enabled
    }

    fun stop() {
        if (!active) return
        runCatching { audioManager.isSpeakerphoneOn = previousSpeaker }
        runCatching { audioManager.mode = previousMode }
        focusRequest?.let { runCatching { audioManager.abandonAudioFocusRequest(it) } }
        focusRequest = null
        active = false
    }
}
