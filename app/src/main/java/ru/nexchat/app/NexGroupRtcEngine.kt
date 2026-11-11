package ru.nexchat.app

import android.content.Context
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

/**
 * Small-room peer mesh for group calls.
 * One local microphone/camera track is shared by all peer connections.
 * The caller must keep the room small (recommended maximum: 5 participants including self).
 */
class NexGroupRtcEngine(
    context: Context,
    private val sendSignal: (peerId: String, type: String, payload: JSONObject) -> Unit,
    private val onState: (peerId: String, state: String) -> Unit,
    private val onRemoteVideo: (peerId: String, track: VideoTrack?) -> Unit
) {
    private data class PeerSlot(
        val connection: PeerConnection,
        var remoteDescriptionSet: Boolean = false,
        val pendingIce: MutableList<IceCandidate> = mutableListOf()
    )

    private val appContext = context.applicationContext
    private val callAudioRoute = CallAudioRoute(appContext)
    private val eglBase = EglBase.create()
    private var factory: PeerConnectionFactory? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var cameraCapturer: CameraVideoCapturer? = null
    private var textureHelper: SurfaceTextureHelper? = null
    private val peers = linkedMapOf<String, PeerSlot>()
    private var videoEnabled = false
    private var closed = false

    val eglContext: EglBase.Context get() = eglBase.eglBaseContext
    val localVideoTrack: VideoTrack? get() = videoTrack
    val remotePeerIds: Set<String> get() = peers.keys.toSet()

    fun start(video: Boolean) {
        if (closed || factory != null) return
        videoEnabled = video
        try {
            callAudioRoute.start()
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
            )
            factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
            audioSource = factory!!.createAudioSource(MediaConstraints())
            audioTrack = factory!!.createAudioTrack("nexchat-group-audio", audioSource)
            if (video) startCamera()
            onState("", "Групповое медиа готово")
        } catch (e: Exception) {
            onState("", "Не удалось запустить групповое медиа: ${e.message ?: "ошибка"}")
            close()
        }
    }

    private fun iceServers(): List<PeerConnection.IceServer> {
        val servers = mutableListOf(
            PeerConnection.IceServer.builder("stun:stun.nextcloud.com:443").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun.sipgate.net:3478").createIceServer()
        )
        val urls = BuildConfig.NEXCHAT_TURN_URLS.split(',', ';')
            .map { it.trim() }
            .filter { it.startsWith("turn:") || it.startsWith("turns:") }
        val username = BuildConfig.NEXCHAT_TURN_USERNAME
        val credential = BuildConfig.NEXCHAT_TURN_CREDENTIAL
        if (username.isNotBlank() && credential.isNotBlank()) {
            urls.forEach { url ->
                servers += PeerConnection.IceServer.builder(url)
                    .setUsername(username)
                    .setPassword(credential)
                    .createIceServer()
            }
        }
        return servers
    }

    private fun startCamera() {
        val enumerator = Camera2Enumerator(appContext)
        val cameraName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
            ?: throw IllegalStateException("Камера не найдена")
        cameraCapturer = enumerator.createCapturer(cameraName, null)
            ?: throw IllegalStateException("Не удалось открыть камеру")
        textureHelper = SurfaceTextureHelper.create("NexChatGroupCamera", eglBase.eglBaseContext)
        videoSource = factory!!.createVideoSource(false)
        cameraCapturer!!.initialize(textureHelper, appContext, videoSource!!.capturerObserver)
        cameraCapturer!!.startCapture(640, 480, 24)
        videoTrack = factory!!.createVideoTrack("nexchat-group-video", videoSource)
    }

    private fun peer(peerId: String): PeerSlot? {
        if (closed || peerId.isBlank() || peerId == "self") return null
        peers[peerId]?.let { return it }
        val localFactory = factory ?: return null
        val config = PeerConnection.RTCConfiguration(iceServers()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        val observer = object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                onState(peerId, when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> "Соединение установлено"
                    PeerConnection.IceConnectionState.CHECKING -> "Устанавливаем соединение…"
                    PeerConnection.IceConnectionState.DISCONNECTED -> "Связь с участником прервана"
                    PeerConnection.IceConnectionState.FAILED -> "Не удалось соединиться с участником. Может потребоваться TURN."
                    PeerConnection.IceConnectionState.CLOSED -> "Участник отключился"
                    else -> "Подключаем участника…"
                })
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (candidate != null) sendSignal(
                    peerId, "ice",
                    JSONObject().put("sdpMid", candidate.sdpMid)
                        .put("sdpMLineIndex", candidate.sdpMLineIndex)
                        .put("candidate", candidate.sdp)
                )
            }
            override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>?) {}
            override fun onAddStream(stream: org.webrtc.MediaStream?) {
                val track = stream?.videoTracks?.firstOrNull()
                if (track != null) onRemoteVideo(peerId, track)
            }
            override fun onRemoveStream(stream: org.webrtc.MediaStream?) {
                onRemoteVideo(peerId, null)
            }
            override fun onDataChannel(dataChannel: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<org.webrtc.MediaStream>?) {
                val track = receiver?.track() as? VideoTrack
                if (track != null) onRemoteVideo(peerId, track)
            }
        }
        val connection = localFactory.createPeerConnection(config, observer) ?: run {
            onState(peerId, "Не удалось создать соединение с участником")
            return null
        }
        val slot = PeerSlot(connection)
        peers[peerId] = slot
        val localAudio = audioTrack ?: return slot
        connection.addTrack(localAudio, listOf("nexchat-group-stream"))
        if (videoEnabled) videoTrack?.let { connection.addTrack(it, listOf("nexchat-group-stream")) }
        return slot
    }

    fun createOffer(peerId: String) {
        val slot = peer(peerId) ?: return
        slot.connection.createOffer(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription?) {
                if (description == null) return
                slot.connection.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        sendSignal(peerId, "offer", JSONObject()
                            .put("sdp", description.description)
                            .put("video", videoEnabled))
                    }
                    override fun onSetFailure(error: String?) { onState(peerId, "Не удалось подготовить предложение: $error") }
                    override fun onCreateSuccess(description: SessionDescription?) {}
                    override fun onCreateFailure(error: String?) {}
                }, description)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) { onState(peerId, "Не удалось создать предложение: $error") }
            override fun onSetFailure(error: String?) {}
        }, MediaConstraints())
    }

    fun handleSignal(peerId: String, type: String, payload: JSONObject) {
        val slot = peer(peerId) ?: return
        when (type) {
            "offer" -> {
                val sdp = payload.optString("sdp")
                if (sdp.isBlank()) return
                slot.connection.setRemoteDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        slot.remoteDescriptionSet = true
                        slot.pendingIce.forEach { slot.connection.addIceCandidate(it) }
                        slot.pendingIce.clear()
                        slot.connection.createAnswer(object : SdpObserver {
                            override fun onCreateSuccess(description: SessionDescription?) {
                                if (description == null) return
                                slot.connection.setLocalDescription(object : SdpObserver {
                                    override fun onSetSuccess() {
                                        sendSignal(peerId, "answer", JSONObject().put("sdp", description.description))
                                    }
                                    override fun onSetFailure(error: String?) { onState(peerId, "Не удалось отправить ответ: $error") }
                                    override fun onCreateSuccess(description: SessionDescription?) {}
                                    override fun onCreateFailure(error: String?) {}
                                }, description)
                            }
                            override fun onSetSuccess() {}
                            override fun onCreateFailure(error: String?) { onState(peerId, "Не удалось принять предложение: $error") }
                            override fun onSetFailure(error: String?) {}
                        }, MediaConstraints())
                    }
                    override fun onSetFailure(error: String?) { onState(peerId, "Ошибка предложения участника: $error") }
                    override fun onCreateSuccess(description: SessionDescription?) {}
                    override fun onCreateFailure(error: String?) {}
                }, SessionDescription(SessionDescription.Type.OFFER, sdp))
            }
            "answer" -> {
                val sdp = payload.optString("sdp")
                if (sdp.isNotBlank()) slot.connection.setRemoteDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        slot.remoteDescriptionSet = true
                        slot.pendingIce.forEach { slot.connection.addIceCandidate(it) }
                        slot.pendingIce.clear()
                    }
                    override fun onSetFailure(error: String?) { onState(peerId, "Ошибка ответа участника: $error") }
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
                if (slot.remoteDescriptionSet) slot.connection.addIceCandidate(candidate)
                else slot.pendingIce.add(candidate)
            }
            "cancel", "reject", "busy", "hangup", "missed" -> closePeer(peerId)
        }
    }

    fun setMicrophoneEnabled(enabled: Boolean) { audioTrack?.setEnabled(enabled) }
    fun setLoudspeakerEnabled(enabled: Boolean) { callAudioRoute.setLoudspeaker(enabled) }
    fun setCameraEnabled(enabled: Boolean) {
        if (videoEnabled) videoTrack?.setEnabled(enabled)
    }

    fun closePeer(peerId: String) {
        val slot = peers.remove(peerId) ?: return
        runCatching { slot.connection.close() }
        runCatching { slot.connection.dispose() }
        onRemoteVideo(peerId, null)
        onState(peerId, "Участник отключён")
    }

    fun close() {
        if (closed) return
        closed = true
        callAudioRoute.stop()
        peers.keys.toList().forEach { peerId ->
            val slot = peers.remove(peerId) ?: return@forEach
            runCatching { slot.connection.close() }
            runCatching { slot.connection.dispose() }
            onRemoteVideo(peerId, null)
        }
        runCatching { cameraCapturer?.stopCapture() }
        runCatching { cameraCapturer?.dispose() }
        runCatching { videoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { audioTrack?.dispose() }
        runCatching { audioSource?.dispose() }
        runCatching { factory?.dispose() }
        runCatching { textureHelper?.dispose() }
        runCatching { eglBase.release() }
        cameraCapturer = null
        factory = null
    }
}
