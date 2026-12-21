package ru.nexchat.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * Peer-to-peer WebRTC media engine. Signaling is transported separately by SupabaseChat.
 * The caller owns this object and must call close() when the call screen leaves.
 */
class NexRtcEngine(
    context: Context,
    private val sendSignal: (type: String, payload: JSONObject) -> Unit,
    private val onState: (String) -> Unit,
    private val onRemoteVideo: (VideoTrack?) -> Unit,
    private val configuredIceServers: List<PeerConnection.IceServer>? = null
) {
    private val appContext = context.applicationContext
    private val eglBase = EglBase.create()
    private var factory: PeerConnectionFactory? = null
    private var audioDeviceModule: JavaAudioDeviceModule? = null
    private var peer: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var cameraCapturer: CameraVideoCapturer? = null
    private var textureHelper: SurfaceTextureHelper? = null
    private var remoteVideo: VideoTrack? = null
    private var remoteAudioTrackReceived = false
    private var iceTransportConnected = false

    private fun updateMediaConnectionState() {
        if (closed) return
        if (iceTransportConnected && remoteAudioTrackReceived) {
            onState("Медиаканал готов")
        } else if (iceTransportConnected) {
            onState("Сетевой канал установлен; ожидаем аудиопоток…")
        }
    }
    private var closed = false
    private val callAudioRoute = CallAudioRoute(appContext)
    private var videoEnabled = false
    private var remoteDescriptionSet = false
    private val pendingIce = mutableListOf<IceCandidate>()
    private var hostCandidateCount = 0
    private var srflxCandidateCount = 0
    private var relayCandidateCount = 0
    private var otherCandidateCount = 0

    private fun iceDiagnostics(): String =
        "Кандидаты сети: host=$hostCandidateCount, srflx=$srflxCandidateCount, relay=$relayCandidateCount, other=$otherCandidateCount."

    val eglContext get() = eglBase.eglBaseContext
    val localVideoTrack get() = videoTrack

    fun setMicrophoneEnabled(enabled: Boolean) {
        audioTrack?.setEnabled(enabled)
    }

    fun setCameraEnabled(enabled: Boolean) {
        if (!videoEnabled) return
        videoTrack?.setEnabled(enabled)
        if (enabled) onState("Камера включена") else onState("Камера выключена")
    }

    fun setLoudspeakerEnabled(enabled: Boolean) {
        callAudioRoute.setLoudspeaker(enabled)
    }

    fun start(video: Boolean) {
        if (closed || peer != null) return
        videoEnabled = video
        try {
            callAudioRoute.start()
            val init = PeerConnectionFactory.InitializationOptions.builder(appContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
            PeerConnectionFactory.initialize(init)
            // Use Android's voice-communication audio path explicitly for capture and playout.
            audioDeviceModule = JavaAudioDeviceModule.builder(appContext)
                .setAudioSource(android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()
            factory = PeerConnectionFactory.builder()
                .setAudioDeviceModule(audioDeviceModule)
                .createPeerConnectionFactory()

            val audioConstraints = MediaConstraints()
            audioSource = factory!!.createAudioSource(audioConstraints)
            audioTrack = factory!!.createAudioTrack("nexchat-audio", audioSource).apply {
                setEnabled(true)
                setVolume(1.0)
            }
            val iceServers = configuredIceServers?.toMutableList() ?: mutableListOf(
                PeerConnection.IceServer.builder("stun:stun.nextcloud.com:443").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun.sipgate.net:3478").createIceServer()
            )
            if (configuredIceServers == null) {
                val turnUrls = BuildConfig.NEXCHAT_TURN_URLS.split(',', ';')
                    .map { it.trim() }
                    .filter { it.startsWith("turn:") || it.startsWith("turns:") }
                val turnUsername = BuildConfig.NEXCHAT_TURN_USERNAME
                val turnCredential = BuildConfig.NEXCHAT_TURN_CREDENTIAL
                if (turnUsername.isNotBlank() && turnCredential.isNotBlank()) {
                    turnUrls.forEach { url ->
                        iceServers += PeerConnection.IceServer.builder(url)
                            .setUsername(turnUsername).setPassword(turnCredential).createIceServer()
                    }
                }
            }
            val config = PeerConnection.RTCConfiguration(iceServers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            }
            peer = factory!!.createPeerConnection(config, observer)
                ?: throw IllegalStateException("Не удалось создать WebRTC-соединение")
            peer!!.addTrack(audioTrack, listOf("nexchat-stream"))

            if (video) startCamera()
            onState(
                if (iceServers.any { it.urls.any { url -> url.startsWith("turn:") || url.startsWith("turns:") } }) {
                    "Медиа готово. TURN настроен, ожидаем соединение…"
                } else {
                    "Медиа готово. Ожидаем соединение через доступные STUN-серверы…"
                }
            )
        } catch (e: Exception) {
            onState("Ошибка запуска звонка: ${e.message ?: "неизвестная ошибка"}")
            close()
        }
    }

    private fun startCamera() {
        val enumerator = Camera2Enumerator(appContext)
        val cameraName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
            ?: throw IllegalStateException("Камера не найдена")
        cameraCapturer = enumerator.createCapturer(cameraName, null)
            ?: throw IllegalStateException("Не удалось открыть камеру")
        textureHelper = SurfaceTextureHelper.create("NexChatCamera", eglBase.eglBaseContext)
        videoSource = factory!!.createVideoSource(false)
        cameraCapturer!!.initialize(textureHelper, appContext, videoSource!!.capturerObserver)
        cameraCapturer!!.startCapture(640, 480, 24)
        videoTrack = factory!!.createVideoTrack("nexchat-video", videoSource)
        peer!!.addTrack(videoTrack, listOf("nexchat-stream"))
    }

    fun createOffer() {
        val pc = peer ?: return
        pc.createOffer(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription?) {
                if (description == null) return
                pc.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        sendSignal("offer", JSONObject().put("sdp", description.description).put("video", videoEnabled))
                    }
                    override fun onSetFailure(error: String?) { onState("Не удалось подготовить звонок: $error") }
                    override fun onCreateSuccess(description: SessionDescription?) {}
                    override fun onCreateFailure(error: String?) {}
                }, description)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) { onState("Не удалось создать предложение звонка: $error") }
            override fun onSetFailure(error: String?) {}
        }, MediaConstraints())
    }

    fun handleSignal(type: String, payload: JSONObject) {
        val pc = peer ?: return
        when (type) {
            "offer" -> {
                val sdp = payload.optString("sdp")
                if (sdp.isBlank()) return
                pc.setRemoteDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        remoteDescriptionSet = true
                        pendingIce.forEach { pc.addIceCandidate(it) }
                        pendingIce.clear()
                        pc.createAnswer(object : SdpObserver {
                            override fun onCreateSuccess(description: SessionDescription?) {
                                if (description == null) return
                                pc.setLocalDescription(object : SdpObserver {
                                    override fun onSetSuccess() {
                                        sendSignal("answer", JSONObject().put("sdp", description.description))
                                    }
                                    override fun onSetFailure(error: String?) { onState("Не удалось отправить ответ: $error") }
                                    override fun onCreateSuccess(description: SessionDescription?) {}
                                    override fun onCreateFailure(error: String?) {}
                                }, description)
                            }
                            override fun onSetSuccess() {}
                            override fun onCreateFailure(error: String?) { onState("Не удалось принять звонок: $error") }
                            override fun onSetFailure(error: String?) {}
                        }, MediaConstraints())
                    }
                    override fun onSetFailure(error: String?) { onState("Ошибка входящего звонка: $error") }
                    override fun onCreateSuccess(description: SessionDescription?) {}
                    override fun onCreateFailure(error: String?) {}
                }, SessionDescription(SessionDescription.Type.OFFER, sdp))
            }
            "answer" -> {
                val sdp = payload.optString("sdp")
                if (sdp.isNotBlank()) pc.setRemoteDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        remoteDescriptionSet = true
                        pendingIce.forEach { pc.addIceCandidate(it) }
                        pendingIce.clear()
                    }
                    override fun onSetFailure(error: String?) { onState("Ошибка ответа на звонок: $error") }
                    override fun onCreateSuccess(description: SessionDescription?) {}
                    override fun onCreateFailure(error: String?) {}
                }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
            }
            "ice" -> {
                val candidate = IceCandidate(
                    payload.optString("sdpMid"),
                    payload.optInt("sdpMLineIndex"),
                    payload.optString("candidate")
                )
                if (remoteDescriptionSet) pc.addIceCandidate(candidate) else pendingIce.add(candidate)
            }
            "cancel", "reject", "busy", "hangup", "missed" -> onState(
                when (type) {
                    "reject" -> "Звонок отклонён."
                    "busy" -> "Собеседник занят."
                    "cancel" -> "Звонок отменён."
                    "missed" -> "Пропущенный вызов."
                    else -> "Звонок завершён."
                }
            )
        }
    }

    private val noopSdpObserver = object : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) { onState("Не удалось применить параметры звонка: $error") }
    }

    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            iceTransportConnected = state == PeerConnection.IceConnectionState.CONNECTED || state == PeerConnection.IceConnectionState.COMPLETED
            if (iceTransportConnected) {
                updateMediaConnectionState()
                return
            }
            onState(when (state) {
                PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> "Сетевой канал установлен; ожидаем аудиопоток…"
                PeerConnection.IceConnectionState.CHECKING -> "Устанавливаем соединение…"
                PeerConnection.IceConnectionState.DISCONNECTED -> "Сетевое соединение прервано"
                PeerConnection.IceConnectionState.FAILED -> {
                    val relayHint = if (relayCandidateCount == 0) {
                        " TURN-кандидат не обнаружен."
                    } else {
                        " TURN-кандидат обнаружен, но соединение не установлено."
                    }
                    "Не удалось установить соединение.$relayHint ${iceDiagnostics()}"
                }
                PeerConnection.IceConnectionState.CLOSED -> "Звонок завершён"
                else -> "Подключаемся…"
            })
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidate(candidate: IceCandidate?) {
            if (candidate != null) {
                when {
                    candidate.sdp.contains(" typ host") -> hostCandidateCount++
                    candidate.sdp.contains(" typ srflx") -> srflxCandidateCount++
                    candidate.sdp.contains(" typ relay") -> relayCandidateCount++
                    else -> otherCandidateCount++
                }
                sendSignal(
                    "ice",
                    JSONObject().put("sdpMid", candidate.sdpMid)
                        .put("sdpMLineIndex", candidate.sdpMLineIndex)
                        .put("candidate", candidate.sdp)
                )
            }
        }
        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>?) {}
        override fun onAddStream(stream: org.webrtc.MediaStream?) {
            // Explicitly enable remote audio: some devices/builds deliver the legacy
            // MediaStream callback even when onAddTrack is also implemented.
            stream?.audioTracks?.forEach { track -> track.setEnabled(true); track.setVolume(1.0); remoteAudioTrackReceived = true }
            updateMediaConnectionState()
            val track = stream?.videoTracks?.firstOrNull()
            if (track != null) {
                track.setEnabled(true)
                remoteVideo = track
                onRemoteVideo(track)
            }
        }
        override fun onRemoveStream(stream: org.webrtc.MediaStream?) {
            remoteVideo = null
            onRemoteVideo(null)
        }
        override fun onDataChannel(dataChannel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
        override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<org.webrtc.MediaStream>?) {
            when (val track = receiver?.track()) {
                is AudioTrack -> {
                    // Explicitly unmute and restore full playout volume on the receiving peer.
                    track.setEnabled(true)
                    track.setVolume(1.0)
                    remoteAudioTrackReceived = true
                    updateMediaConnectionState()
                }
                is VideoTrack -> {
                    track.setEnabled(true)
                    remoteVideo = track
                    onRemoteVideo(track)
                }
            }
            mediaStreams?.forEach { stream ->
                stream.audioTracks.forEach { it.setEnabled(true) }
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        callAudioRoute.stop()
        onRemoteVideo(null)
        pendingIce.clear()
        remoteAudioTrackReceived = false
        iceTransportConnected = false
        runCatching { cameraCapturer?.stopCapture() }
        runCatching { cameraCapturer?.dispose() }
        runCatching { videoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { audioTrack?.dispose() }
        runCatching { audioSource?.dispose() }
        runCatching { peer?.close() }
        runCatching { peer?.dispose() }
        runCatching { factory?.dispose() }
        runCatching { audioDeviceModule?.release() }
        audioDeviceModule = null
        runCatching { textureHelper?.dispose() }
        runCatching { eglBase.release() }
        cameraCapturer = null
        peer = null
        factory = null
    }
}
