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

/**
 * Small-room WebRTC mesh. A single local microphone/camera track is shared by
 * every peer connection; signaling is routed independently to each participant.
 * Keep rooms small (up to five total participants) to avoid quadratic bandwidth.
 */
class GroupCallMeshEngine(
    context: Context,
    private val sendSignal: (peerId: String, type: String, payload: JSONObject) -> Unit,
    private val onPeerState: (peerId: String, state: String) -> Unit,
    private val onRemoteVideo: (peerId: String, track: VideoTrack?) -> Unit,
    private val configuredIceServers: List<PeerConnection.IceServer>? = null
) {
    private data class PeerState(
        val connection: PeerConnection,
        var remoteDescriptionSet: Boolean = false,
        val pendingIce: MutableList<IceCandidate> = mutableListOf()
    )

    private val appContext = context.applicationContext
    private val egl = EglBase.create()
    private var factory: PeerConnectionFactory? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var camera: CameraVideoCapturer? = null
    private var texture: SurfaceTextureHelper? = null
    private val peers = linkedMapOf<String, PeerState>()
    private var closed = false
    private val callAudioRoute = CallAudioRoute(appContext)
    private var videoEnabled = false

    val eglContext get() = egl.eglBaseContext

    fun start(video: Boolean) {
        if (closed || factory != null) return
        videoEnabled = video
        try {
            callAudioRoute.start()
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .setEnableInternalTracer(false).createInitializationOptions()
            )
            factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
            audioSource = factory!!.createAudioSource(MediaConstraints())
            audioTrack = factory!!.createAudioTrack("nexchat-group-audio", audioSource)
            if (video) startCamera()
            onPeerState("", "Групповое медиа готово")
        } catch (e: Exception) {
            onPeerState("", "Ошибка запуска группового звонка: ${e.message ?: "неизвестная ошибка"}")
            close()
        }
    }

    private fun startCamera() {
        val enumerator = Camera2Enumerator(appContext)
        val name = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
            ?: throw IllegalStateException("Камера не найдена")
        camera = enumerator.createCapturer(name, null)
            ?: throw IllegalStateException("Не удалось открыть камеру")
        texture = SurfaceTextureHelper.create("NexChatGroupCamera", egl.eglBaseContext)
        videoSource = factory!!.createVideoSource(false)
        camera!!.initialize(texture!!, appContext, videoSource!!.capturerObserver)
        camera!!.startCapture(640, 480, 20)
        videoTrack = factory!!.createVideoTrack("nexchat-group-video", videoSource)
    }

    fun setMicrophoneEnabled(enabled: Boolean) { audioTrack?.setEnabled(enabled) }
    fun setCameraEnabled(enabled: Boolean) { videoTrack?.setEnabled(enabled) }
    fun setLoudspeakerEnabled(enabled: Boolean) { callAudioRoute.setLoudspeaker(enabled) }

    fun addPeer(peerId: String, createOffer: Boolean) {
        if (closed || peerId.isBlank() || peers.containsKey(peerId)) return
        try {
            val iceServers = configuredIceServers?.toMutableList() ?: mutableListOf(
                PeerConnection.IceServer.builder("stun:stun.nextcloud.com:443").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun.sipgate.net:3478").createIceServer()
            )
            if (configuredIceServers == null) {
                val urls = BuildConfig.NEXCHAT_TURN_URLS.split(',', ';').map { it.trim() }
                    .filter { it.startsWith("turn:") || it.startsWith("turns:") }
                val username = BuildConfig.NEXCHAT_TURN_USERNAME
                val credential = BuildConfig.NEXCHAT_TURN_CREDENTIAL
                if (username.isNotBlank() && credential.isNotBlank()) {
                    urls.forEach { iceServers += PeerConnection.IceServer.builder(it).setUsername(username).setPassword(credential).createIceServer() }
                }
            }
            val config = PeerConnection.RTCConfiguration(iceServers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            }
            val pc = factory?.createPeerConnection(config, observerFor(peerId))
                ?: throw IllegalStateException("Не удалось создать соединение с участником")
            audioTrack?.let { pc.addTrack(it, listOf("nexchat-group-stream")) }
            videoTrack?.let { pc.addTrack(it, listOf("nexchat-group-stream")) }
            peers[peerId] = PeerState(pc)
            if (createOffer) createOffer(peerId, pc)
        } catch (e: Exception) {
            onPeerState(peerId, "Не удалось подключить участника: ${e.message ?: "ошибка"}")
        }
    }

    private fun createOffer(peerId: String, pc: PeerConnection) {
        pc.createOffer(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription?) {
                if (description == null) return
                pc.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() { sendSignal(peerId, "offer", JSONObject().put("sdp", description.description).put("video", videoEnabled)) }
                    override fun onSetFailure(error: String?) { onPeerState(peerId, "Ошибка подготовки предложения: $error") }
                    override fun onCreateSuccess(description: SessionDescription?) {}
                    override fun onCreateFailure(error: String?) {}
                }, description)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) { onPeerState(peerId, "Не удалось создать предложение: $error") }
            override fun onSetFailure(error: String?) {}
        }, MediaConstraints())
    }

    fun handleSignal(peerId: String, type: String, payload: JSONObject) {
        if (type == "offer" && !peers.containsKey(peerId)) addPeer(peerId, false)
        val state = peers[peerId] ?: return
        val pc = state.connection
        when (type) {
            "offer", "answer" -> {
                val sdp = payload.optString("sdp")
                if (sdp.isBlank()) return
                val descType = if (type == "offer") SessionDescription.Type.OFFER else SessionDescription.Type.ANSWER
                pc.setRemoteDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        state.remoteDescriptionSet = true
                        state.pendingIce.forEach { pc.addIceCandidate(it) }
                        state.pendingIce.clear()
                        if (type == "offer") {
                            pc.createAnswer(object : SdpObserver {
                                override fun onCreateSuccess(description: SessionDescription?) {
                                    if (description == null) return
                                    pc.setLocalDescription(object : SdpObserver {
                                        override fun onSetSuccess() { sendSignal(peerId, "answer", JSONObject().put("sdp", description.description)) }
                                        override fun onSetFailure(error: String?) { onPeerState(peerId, "Ошибка отправки ответа: $error") }
                                        override fun onCreateSuccess(description: SessionDescription?) {}
                                        override fun onCreateFailure(error: String?) {}
                                    }, description)
                                }
                                override fun onSetSuccess() {}
                                override fun onCreateFailure(error: String?) { onPeerState(peerId, "Не удалось ответить: $error") }
                                override fun onSetFailure(error: String?) {}
                            }, MediaConstraints())
                        }
                    }
                    override fun onSetFailure(error: String?) { onPeerState(peerId, "Ошибка SDP: $error") }
                    override fun onCreateSuccess(description: SessionDescription?) {}
                    override fun onCreateFailure(error: String?) {}
                }, SessionDescription(descType, sdp))
            }
            "ice" -> {
                val candidate = IceCandidate(payload.optString("sdpMid"), payload.optInt("sdpMLineIndex"), payload.optString("candidate"))
                if (state.remoteDescriptionSet) pc.addIceCandidate(candidate) else state.pendingIce.add(candidate)
            }
            "hangup", "left" -> removePeer(peerId)
        }
    }

    private fun observerFor(peerId: String) = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            onPeerState(peerId, when (state) {
                PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> "Подключён"
                PeerConnection.IceConnectionState.CHECKING -> "Соединяем…"
                PeerConnection.IceConnectionState.DISCONNECTED -> "Связь прервана"
                PeerConnection.IceConnectionState.FAILED -> "Не удалось соединиться — проверь TURN"
                PeerConnection.IceConnectionState.CLOSED -> "Отключён"
                else -> "Подключаемся…"
            })
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidate(candidate: IceCandidate?) {
            if (candidate != null) sendSignal(peerId, "ice", JSONObject()
                .put("sdpMid", candidate.sdpMid).put("sdpMLineIndex", candidate.sdpMLineIndex).put("candidate", candidate.sdp))
        }
        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>?) {}
        override fun onAddStream(stream: org.webrtc.MediaStream?) {
            stream?.videoTracks?.firstOrNull()?.let { it.setEnabled(true); onRemoteVideo(peerId, it) }
        }
        override fun onRemoveStream(stream: org.webrtc.MediaStream?) { onRemoteVideo(peerId, null) }
        override fun onDataChannel(dataChannel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
        override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<org.webrtc.MediaStream>?) {
            (receiver?.track() as? VideoTrack)?.let { it.setEnabled(true); onRemoteVideo(peerId, it) }
        }
    }

    fun removePeer(peerId: String) {
        val state = peers.remove(peerId) ?: return
        onRemoteVideo(peerId, null)
        runCatching { state.connection.close() }
        runCatching { state.connection.dispose() }
        onPeerState(peerId, "Участник отключился")
    }

    fun close() {
        if (closed) return
        closed = true
        callAudioRoute.stop()
        peers.keys.toList().forEach(::removePeer)
        runCatching { camera?.stopCapture() }
        runCatching { camera?.dispose() }
        runCatching { videoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { audioTrack?.dispose() }
        runCatching { audioSource?.dispose() }
        runCatching { factory?.dispose() }
        runCatching { texture?.dispose() }
        runCatching { egl.release() }
        camera = null
        factory = null
    }
}
