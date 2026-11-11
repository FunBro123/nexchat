package ru.nexchat.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * Routes call audio to a connected Bluetooth headset when available.
 * Android 12+ uses communication devices; older Android versions use SCO.
 */
internal class CallAudioRoute(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var previousMode = AudioManager.MODE_NORMAL
    private var previousSpeaker = false
    private var focusRequest: AudioFocusRequest? = null
    private var active = false
    private var loudspeaker = false
    private var previousCommunicationDevice: android.media.AudioDeviceInfo? = null
    private var scoStarted = false

    fun start() {
        if (active) return
        active = true
        previousMode = audioManager.mode
        previousSpeaker = audioManager.isSpeakerphoneOn
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            previousCommunicationDevice = audioManager.communicationDevice
        }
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
        routeToPreferredDevice()
    }

    private fun routeToPreferredDevice() {
        if (!active) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = audioManager.availableCommunicationDevices
            val bluetooth = devices.firstOrNull {
                it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }
            val wired = devices.firstOrNull {
                it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
            }
            val speaker = devices.firstOrNull {
                it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }
            val target = when {
                loudspeaker -> speaker
                else -> bluetooth ?: wired ?: devices.firstOrNull {
                    it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                } ?: speaker
            }
            if (target != null) audioManager.setCommunicationDevice(target)
        } else {
            val hasBluetooth = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            }
            if (hasBluetooth && !loudspeaker) {
                @Suppress("DEPRECATION")
                runCatching {
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                    scoStarted = true
                }
            } else {
                @Suppress("DEPRECATION")
                runCatching { audioManager.isBluetoothScoOn = false }
                audioManager.isSpeakerphoneOn = loudspeaker
            }
        }
    }

    fun setLoudspeaker(enabled: Boolean) {
        loudspeaker = enabled
        if (active) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                @Suppress("DEPRECATION")
                runCatching { audioManager.isBluetoothScoOn = false }
                if (enabled) audioManager.isSpeakerphoneOn = true
            }
            routeToPreferredDevice()
        }
    }

    fun stop() {
        if (!active) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
            previousCommunicationDevice?.let { old ->
                runCatching { audioManager.setCommunicationDevice(old) }
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                audioManager.isBluetoothScoOn = false
                if (scoStarted) audioManager.stopBluetoothSco()
            }
            runCatching { audioManager.isSpeakerphoneOn = previousSpeaker }
        }
        runCatching { audioManager.mode = previousMode }
        focusRequest?.let { runCatching { audioManager.abandonAudioFocusRequest(it) } }
        focusRequest = null
        previousCommunicationDevice = null
        scoStarted = false
        active = false
    }
}
