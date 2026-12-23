package ru.nexchat.app

// Chat history search is available on Android and uses the authenticated Supabase session.

import android.os.Bundle
import android.net.Uri
import android.content.Intent
import android.media.MediaRecorder
import android.media.MediaPlayer
import java.util.UUID
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import coil.compose.AsyncImage
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import org.webrtc.EglBase
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

@androidx.media3.common.util.UnstableApi
private suspend fun compressVideoForChat(context: android.content.Context, sourceUri: Uri): File =
    kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
        val output = File(context.cacheDir, "nexchat_video_${System.currentTimeMillis()}.mp4")
        // Crop to the square field shown in the circular preview. MP4 has no
        // transparent circular alpha; the app renders this square through a circle.
        val retriever = android.media.MediaMetadataRetriever()
        val dimensions = runCatching {
            retriever.setDataSource(context, sourceUri)
            val w = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull() ?: 1f
            val h = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull() ?: 1f
            val rotation = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) h to w else w to h
        }.getOrDefault(1f to 1f)
        runCatching { retriever.release() }
        val (w, h) = dimensions
        val aspect = (w / h).coerceAtLeast(0.01f)
        val crop = if (aspect > 1.001f) {
            val half = (1f / aspect).coerceIn(0.01f, 1f)
            androidx.media3.effect.Crop(-half, half, -1f, 1f)
        } else if (aspect < 0.999f) {
            val half = aspect.coerceIn(0.01f, 1f)
            androidx.media3.effect.Crop(-1f, 1f, -half, half)
        } else null
        val videoEffects = buildList<androidx.media3.common.Effect> {
            if (crop != null) add(crop)
            add(androidx.media3.effect.Presentation.createForHeight(480))
        }
        val item = androidx.media3.transformer.EditedMediaItem.Builder(
            androidx.media3.common.MediaItem.fromUri(sourceUri)
        ).setEffects(androidx.media3.transformer.Effects(emptyList(), videoEffects)).build()
        val transformer = androidx.media3.transformer.Transformer.Builder(context)
            .setVideoMimeType(androidx.media3.common.MimeTypes.VIDEO_H264)
            .setAudioMimeType(androidx.media3.common.MimeTypes.AUDIO_AAC)
            .addListener(object : androidx.media3.transformer.Transformer.Listener {
                override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: androidx.media3.transformer.ExportResult) {
                    if (continuation.isActive) continuation.resumeWith(Result.success(output)) else output.delete()
                }
                override fun onError(composition: androidx.media3.transformer.Composition, exportResult: androidx.media3.transformer.ExportResult, exportException: androidx.media3.transformer.ExportException) {
                    output.delete()
                    if (continuation.isActive) continuation.resumeWith(Result.failure(java.io.IOException("Не удалось оптимизировать видео: ${exportException.message}", exportException)))
                }
            }).build()
        continuation.invokeOnCancellation { runCatching { transformer.cancel() }; output.delete() }
        runCatching { transformer.start(item, output.absolutePath) }.onFailure {
            output.delete()
            if (continuation.isActive) continuation.resumeWith(Result.failure(it))
        }
    }

private val Bg = Color(0xFF07111F)
private val Panel = Color(0xCC182B45)
private val Muted = Color(0xFF9BAFC8)
private val Accent = Color(0xFF5C9DFF)
private val Cyan = Color(0xFF8BD8FF)
private val Green = Color(0xFF55DDB0)

private fun Modifier.liquidGlass(shape: RoundedCornerShape = RoundedCornerShape(22.dp)): Modifier = this
    .clip(shape)
    .background(Brush.linearGradient(listOf(Color.White.copy(alpha = .14f), Color.White.copy(alpha = .055f), Color(0xFF78BFFF).copy(alpha = .045f))))
    .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = .30f), Color.White.copy(alpha = .075f), Color(0xFF8BCBFF).copy(alpha = .20f))), shape)

// Keep every chat returned by the server visible; titles are user data,
// so the UI must not silently hide chats based on their names.
private fun visibleChats(chats: List<NexChat>): List<NexChat> = chats

private fun isAudioAttachment(message: NexMessage): Boolean {
    val type = message.messageType.trim().lowercase(Locale.ROOT)
    val mime = message.attachmentMime.orEmpty().trim().lowercase(Locale.ROOT)
    val name = message.attachmentName.orEmpty().lowercase(Locale.ROOT)
    val extension = name.substringAfterLast('.', "")
    return type == "audio" || type == "voice" || mime.startsWith("audio/") ||
        extension in setOf("m4a", "aac", "mp3", "ogg", "opus", "wav", "3gp", "amr")
}

private fun chatTimeLabel(value: String): String {
    return runCatching {
        val raw = value.take(19)
        val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
        }
        val date = parser.parse(raw) ?: return@runCatching ""
        val now = java.util.Calendar.getInstance()
        val messageDay = java.util.Calendar.getInstance().apply { time = date }
        val pattern = if (now.get(java.util.Calendar.YEAR) == messageDay.get(java.util.Calendar.YEAR) &&
            now.get(java.util.Calendar.DAY_OF_YEAR) == messageDay.get(java.util.Calendar.DAY_OF_YEAR)) "HH:mm" else "dd.MM"
        SimpleDateFormat(pattern, Locale.getDefault()).format(date)
    }.getOrDefault("")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NexChatApp() }
    }
}

@Composable
private fun NexChatApp() {
    var page by remember { mutableStateOf("login") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isRegister by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var callNotice by remember { mutableStateOf("") }
    var session by remember { mutableStateOf<AuthSession?>(null) }
    var userId by remember { mutableStateOf("") }
    var chats by remember { mutableStateOf(emptyList<NexChat>()) }
    var stories by remember { mutableStateOf(emptyList<NexStory>()) }
    var selectedChat by remember { mutableStateOf<NexChat?>(null) }
    var messages by remember { mutableStateOf(emptyList<NexMessage>()) }
    var loadingOlderMessages by remember { mutableStateOf(false) }
    var noOlderMessages by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var silentSendEnabled by remember { mutableStateOf(false) }
    var replyingToMessage by remember { mutableStateOf<NexMessage?>(null) }
    var sendingMessage by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var foundUsers by remember { mutableStateOf(emptyList<NexSearchUser>()) }
    var searchNotice by remember { mutableStateOf("") }
    var searchBusy by remember { mutableStateOf(false) }
    var groupTitle by remember { mutableStateOf("") }
    var groupUsernames by remember { mutableStateOf("") }
    var groupNotice by remember { mutableStateOf("") }
    var groupBusy by remember { mutableStateOf(false) }
    var groupMembers by remember { mutableStateOf(emptyList<NexGroupMember>()) }
    var groupInviteUsername by remember { mutableStateOf("") }
    var groupManageNotice by remember { mutableStateOf("") }
    var groupManageBusy by remember { mutableStateOf(false) }
    var activeCallId by remember { mutableStateOf<String?>(null) }
    var activeCallChatId by remember { mutableStateOf<String?>(null) }
    var activeCallPeerId by remember { mutableStateOf<String?>(null) }
    var activeCallTitle by remember { mutableStateOf("Звонок") }
    var activeCallVideo by remember { mutableStateOf(false) }
    var incomingCall by remember { mutableStateOf(false) }
    var callAccepted by remember { mutableStateOf(false) }
    var incomingOffer by remember { mutableStateOf<NexCallSignal?>(null) }
    var callStatus by remember { mutableStateOf("Подготовка звонка…") }
    var callStartedAtMillis by remember { mutableStateOf(0L) }
    var callWasConnected by remember { mutableStateOf(false) }
    var callHistory by remember { mutableStateOf(emptyList<NexCallHistory>()) }
    var chatCallHistory by remember { mutableStateOf(emptyList<NexCallHistory>()) }
    var callEngine by remember { mutableStateOf<NexRtcEngine?>(null) }
    var groupCallEngine by remember { mutableStateOf<GroupCallMeshEngine?>(null) }
    var activeGroupCall by remember { mutableStateOf(false) }
    var groupCallParticipants by remember { mutableStateOf(emptyList<NexGroupCallParticipant>()) }
    val groupPeerStates = remember { mutableStateMapOf<String, String>() }
    val groupMemberNames = remember { mutableStateMapOf<String, String>() }
    val groupRemoteTracks = remember { mutableStateMapOf<String, VideoTrack>() }
    var remoteVideoTrack by remember { mutableStateOf<VideoTrack?>(null) }
    var callMicrophoneEnabled by remember { mutableStateOf(true) }
    var callCameraEnabled by remember { mutableStateOf(true) }
    var callLoudspeakerEnabled by remember { mutableStateOf(false) }
    val processedCallSignalIds = remember { mutableStateListOf<String>() }
    var profileUsername by remember { mutableStateOf("") }
    var profileDisplayName by remember { mutableStateOf("") }
    var profileAvatarPath by remember { mutableStateOf<String?>(null) }
    var profileAvatarUrl by remember { mutableStateOf<String?>(null) }
    var profileNotice by remember { mutableStateOf("") }
    var profileBusy by remember { mutableStateOf(false) }
    var profileBadgeLabel by remember { mutableStateOf<String?>(null) }
    var profileBadgePlatform by remember { mutableStateOf<String?>(null) }
    var isAdminUser by remember { mutableStateOf(false) }
    var adminPasswordSet by remember { mutableStateOf(false) }
    var adminPassword by remember { mutableStateOf("") }
    var adminProfiles by remember { mutableStateOf(emptyList<NexAdminProfile>()) }
    var adminSearch by remember { mutableStateOf("") }
    var adminNotice by remember { mutableStateOf("") }
    var adminBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    SideEffect { SupabaseChat.initialize(context) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    val currentMessages by rememberUpdatedState(messages)

    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        val saved = withContext(Dispatchers.IO) { SessionStore.read(context) }
        if (saved != null) {
            busy = true
            notice = "Восстанавливаю предыдущий вход…"
            val refreshed = withContext(Dispatchers.IO) {
                SupabaseAuth.refresh(saved.refreshToken, saved.email)
            }
            val active = refreshed.session
            if (refreshed.success && active != null) {
                val me = withContext(Dispatchers.IO) { SupabaseChat.currentUser(active.accessToken) }
                if (me.success && me.value != null) {
                    withContext(Dispatchers.IO) { SessionStore.save(context, active) }
                    NexBackgroundService.start(context)
                    NexUnifiedPushManager.registerIfAvailable(context)
                    session = active
                    SupabaseChat.setAccessToken(active.accessToken)
                    userId = me.value.id
                    page = "home"
                    notice = ""
                    val list = withContext(Dispatchers.IO) {
                        SupabaseChat.listChats(active.accessToken, me.value.id)
                    }
                    if (list.success) chats = visibleChats(list.value.orEmpty())
                    else notice = list.message
                } else {
                    notice = me.message.ifBlank { "Не удалось восстановить вход. Войди ещё раз." }
                }
            } else {
                if (refreshed.sessionExpired) {
                    withContext(Dispatchers.IO) { SessionStore.clear(context) }
                    notice = "Сессия завершена. Войди ещё раз."
                } else {
                    notice = refreshed.message.ifBlank { "Не удалось восстановить вход. Проверь интернет и попробуй снова." }
                }
            }
            busy = false
        }
    }

    fun startDirectCall(chat: NexChat, video: Boolean) {
        callNotice = if (chat.isGroup) "Проверяем участников группового звонка…" else "Подготавливаем звонок…"
        val active = session
        if (active == null) {
            callNotice = "Сначала войди в аккаунт."
            notice = "Сначала войди в аккаунт."
            return
        }
        if (chat.isGroup) {
            scope.launch {
                notice = "Подготавливаю групповой звонок…"
                val peers = withContext(Dispatchers.IO) { SupabaseChat.findGroupCallPeers(active.accessToken, chat.id, userId) }
                if (!peers.success) { callNotice = peers.message.ifBlank { "Не удалось проверить участников группы." }; notice = callNotice; return@launch }
                val participantIds = peers.value.orEmpty().distinct().take(4)
                if (participantIds.isEmpty()) {
                    callNotice = "В этой группе пока нет других участников. Добавь хотя бы одного человека, чтобы начать групповой звонок."
                    notice = callNotice
                    return@launch
                }
                val newCallId = UUID.randomUUID().toString()
                val created = withContext(Dispatchers.IO) { SupabaseChat.createGroupCall(active.accessToken, newCallId, chat.id, userId, if (video) "video" else "audio", participantIds) }
                if (!created.success) { callNotice = created.message.ifBlank { "Не удалось создать групповой звонок." }; notice = callNotice; return@launch }
                var inviteError = ""
                participantIds.forEach { peerId ->
                    val sent = withContext(Dispatchers.IO) { SupabaseChat.sendCallSignal(active.accessToken, newCallId, chat.id, userId, peerId, "group_invite", org.json.JSONObject().put("video", video).put("group", true).put("title", chat.title)) }
                    if (!sent.success && inviteError.isBlank()) inviteError = sent.message
                }
                activeCallId = newCallId; activeCallChatId = chat.id; activeCallPeerId = null
                activeCallTitle = chat.title; activeCallVideo = video; activeGroupCall = true
                groupCallParticipants = emptyList(); groupPeerStates.clear(); groupMemberNames.clear(); groupRemoteTracks.clear()
                incomingCall = false; callAccepted = true; incomingOffer = null
                callWasConnected = false; callStartedAtMillis = 0L
                callMicrophoneEnabled = true; callCameraEnabled = true
                callStatus = if (inviteError.isBlank()) "Приглашаем участников…" else "Звонок создан, ошибка приглашения: $inviteError"
                processedCallSignalIds.clear(); page = "call"; notice = ""; callNotice = ""
            }
            return
        }
        scope.launch {
            notice = "Подготавливаю звонок…"
            val peer = withContext(Dispatchers.IO) {
                SupabaseChat.findCallPeer(active.accessToken, chat.id, userId)
            }
            if (!peer.success || peer.value.isNullOrBlank()) {
                callNotice = peer.message.ifBlank { "Не удалось найти собеседника для звонка." }
                notice = callNotice
            } else {
                val newCallId = UUID.randomUUID().toString()
                val saved = withContext(Dispatchers.IO) {
                    SupabaseChat.saveCallHistoryStart(active.accessToken, newCallId, chat.id, userId, peer.value!!, if (video) "video" else "audio")
                }
                if (!saved.success) {
                    notice = saved.message
                    return@launch
                }
                activeCallId = newCallId
                callStartedAtMillis = 0L
                callWasConnected = false
                activeCallChatId = chat.id
                activeCallPeerId = peer.value
                activeCallTitle = chat.title
                activeCallVideo = video
                incomingCall = false
                callAccepted = true
                incomingOffer = null
                callStatus = "Вызываем собеседника…"
                processedCallSignalIds.clear()
                page = "call"
                notice = ""
                callNotice = ""
            }
        }
    }

    fun clearActiveCall() {
        runCatching { callEngine?.close() }
        callEngine = null
        runCatching { groupCallEngine?.close() }
        groupCallEngine = null
        activeGroupCall = false
        groupCallParticipants = emptyList()
        groupPeerStates.clear(); groupMemberNames.clear(); groupRemoteTracks.clear()
        remoteVideoTrack = null
        activeCallId = null
        activeCallChatId = null
        activeCallPeerId = null
        incomingOffer = null
        incomingCall = false
        callAccepted = false
        callMicrophoneEnabled = true
        callCameraEnabled = true
        page = if (selectedChat != null) "chat" else "home"
    }

    suspend fun reloadChats() {
        val active = session ?: return
        val result = withContext(Dispatchers.IO) { SupabaseChat.listChats(active.accessToken, userId) }
        if (result.success) chats = visibleChats(result.value.orEmpty())
        else notice = result.message
    }

    // Refresh persisted direct and group chats whenever the user returns to the chat list.
    LaunchedEffect(session?.accessToken, userId, page) {
        if (page == "home" && session != null && userId.isNotBlank()) reloadChats()
    }

    LaunchedEffect(session?.accessToken, userId) {
        val active = session ?: return@LaunchedEffect
        if (userId.isBlank()) return@LaunchedEffect
        while (true) {
            withContext(Dispatchers.IO) {
                SupabaseChat.updateLastSeen(active.accessToken, userId)
            }
            delay(25_000L)
        }
    }

    LaunchedEffect(session?.accessToken, userId, page) {
        val active = session ?: return@LaunchedEffect
        if (page == "call" || userId.isBlank()) return@LaunchedEffect
        while (true) {
            val result = withContext(Dispatchers.IO) {
                SupabaseChat.loadIncomingCallOffers(active.accessToken, userId)
            }
            val offer = result.value.orEmpty().firstOrNull { it.id !in processedCallSignalIds }
            if (offer != null) {
                processedCallSignalIds.add(offer.id)
                activeGroupCall = offer.signalType == "group_invite"
                activeCallId = offer.callId
                callStartedAtMillis = System.currentTimeMillis()
                callWasConnected = false
                activeCallChatId = offer.chatId
                activeCallPeerId = if (activeGroupCall) null else offer.fromUserId
                activeCallTitle = if (activeGroupCall) offer.payload.optString("title").ifBlank { chats.firstOrNull { it.id == offer.chatId }?.title ?: "Групповой звонок" } else chats.firstOrNull { it.id == offer.chatId }?.title ?: "Входящий звонок"
                activeCallVideo = offer.payload.optBoolean("video", false)
                incomingCall = true
                callAccepted = false
                incomingOffer = offer
                callStatus = if (activeGroupCall) "Входящий групповой ${if (activeCallVideo) "видеозвонок" else "аудиозвонок"}" else if (activeCallVideo) "Входящий видеозвонок" else "Входящий аудиозвонок"
                page = "call"
                break
            }
            delay(1800)
        }
    }

    LaunchedEffect(activeCallId, incomingCall, callAccepted, page) {
        val active = session
        val callId = activeCallId
        val chatId = activeCallChatId
        val peerId = activeCallPeerId
        if (page == "call" && incomingCall && !callAccepted &&
            active != null && callId != null && chatId != null && peerId != null
        ) {
            delay(40_000L)
            if (page == "call" && activeCallId == callId && incomingCall && !callAccepted) {
                callStatus = "Пропущенный вызов."
                withContext(Dispatchers.IO) {
                    SupabaseChat.sendCallSignal(active.accessToken, callId, chatId, userId, peerId, "missed")
                    SupabaseChat.finishCallHistory(active.accessToken, callId, "missed", 0L)
                }
                delay(1200L)
                if (activeCallId == callId) clearActiveCall()
            }
        }
    }

    LaunchedEffect(activeCallId, activeGroupCall, incomingCall, callAccepted, page) {
        if (!activeGroupCall || page != "call" || !incomingCall || callAccepted) return@LaunchedEffect
        val active = session ?: return@LaunchedEffect
        val callId = activeCallId ?: return@LaunchedEffect
        val chatId = activeCallChatId ?: return@LaunchedEffect
        val inviterId = incomingOffer?.fromUserId ?: return@LaunchedEffect
        delay(40_000L)
        if (page == "call" && activeCallId == callId && activeGroupCall && incomingCall && !callAccepted) {
            callStatus = "Групповой звонок пропущен."
            withContext(Dispatchers.IO) {
                SupabaseChat.updateGroupCallParticipant(active.accessToken, callId, userId, "missed")
                SupabaseChat.sendCallSignal(active.accessToken, callId, chatId, userId, inviterId, "missed")
            }
            delay(1000L)
            if (activeCallId == callId) clearActiveCall()
        }
    }

    LaunchedEffect(activeCallId, activeGroupCall, incomingCall, callAccepted, page) {
        if (!activeGroupCall || page != "call" || !incomingCall || callAccepted) return@LaunchedEffect
        val active = session ?: return@LaunchedEffect
        val callId = activeCallId ?: return@LaunchedEffect
        while (page == "call" && activeCallId == callId && activeGroupCall && incomingCall && !callAccepted) {
            val participants = withContext(Dispatchers.IO) {
                SupabaseChat.loadGroupCallParticipants(active.accessToken, callId)
            }
            val own = participants.value.orEmpty().firstOrNull { it.userId == userId }
            if (own?.status in setOf("missed", "left")) {
                callStatus = "Организатор завершил групповой звонок."
                delay(700L)
                if (activeCallId == callId) clearActiveCall()
                break
            }
            delay(1400L)
        }
    }

    LaunchedEffect(activeCallId, callAccepted, page, activeGroupCall) {
        if (activeGroupCall) return@LaunchedEffect
        val active = session
        val callId = activeCallId
        val chatId = activeCallChatId
        val peerId = activeCallPeerId
        val callAttemptStartedAt = System.currentTimeMillis()
        if (page != "call" || !callAccepted || active == null || callId == null || chatId == null || peerId == null) {
            return@LaunchedEffect
        }
        val engine = NexRtcEngine(
            context = context,
            sendSignal = { type, payload ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        SupabaseChat.sendCallSignal(active.accessToken, callId, chatId, userId, peerId, type, payload)
                    }
                    if (!result.success) callStatus = result.message
                }
            },
            onState = {
                callStatus = it
                if (it == "Медиаканал готов" && !callWasConnected) {
                    callWasConnected = true
                    callStartedAtMillis = System.currentTimeMillis()
                }
            },
            onRemoteVideo = { remoteVideoTrack = it },
            configuredIceServers = withContext(Dispatchers.IO) { NexTurnConfig.load(active.accessToken) }
        )
        callEngine = engine
        engine.start(activeCallVideo)
        engine.setMicrophoneEnabled(callMicrophoneEnabled)
        engine.setCameraEnabled(callCameraEnabled)
        val firstOffer = incomingOffer
        if (incomingCall && firstOffer != null) {
            engine.handleSignal("offer", firstOffer.payload)
        } else {
            engine.createOffer()
        }
        val seen = mutableSetOf<String>()
        firstOffer?.let { seen.add(it.id) }
        try {
            while (page == "call" && activeCallId == callId) {
                val signals = withContext(Dispatchers.IO) {
                    SupabaseChat.loadCallSignals(active.accessToken, callId)
                }
                var ended = false
                signals.value.orEmpty().forEach { signal ->
                    if (signal.id !in seen && signal.fromUserId != userId) {
                        seen.add(signal.id)
                        if (signal.signalType in setOf("cancel", "reject", "busy", "hangup", "missed")) {
                            callStatus = when (signal.signalType) {
                                "reject" -> "Собеседник отклонил звонок."
                                "busy" -> "Собеседник занят."
                                "cancel" -> "Звонок отменён."
                                "missed" -> "Вызов не был принят."
                                else -> "Собеседник завершил звонок."
                            }
                            val finalStatus = when (signal.signalType) {
                                "reject" -> "rejected"
                                "busy", "missed" -> "missed"
                                "cancel" -> if (callWasConnected) "completed" else "missed"
                                else -> if (callWasConnected) "completed" else "missed"
                            }
                            val duration = if (callWasConnected) ((System.currentTimeMillis() - callStartedAtMillis) / 1000L).coerceAtLeast(0) else 0L
                            withContext(Dispatchers.IO) {
                                SupabaseChat.finishCallHistory(active.accessToken, callId, finalStatus, duration)
                            }
                            ended = true
                        } else {
                            if (signal.signalType == "answer") {
                                withContext(Dispatchers.IO) {
                                    SupabaseChat.updateCallHistoryStatus(active.accessToken, callId, "ongoing")
                                }
                            }
                            engine.handleSignal(signal.signalType, signal.payload)
                        }
                    }
                }
                if (!ended && !callWasConnected &&
                    System.currentTimeMillis() - callAttemptStartedAt > 45_000L
                ) {
                    callStatus = "Нет ответа. Звонок завершён."
                    withContext(Dispatchers.IO) {
                        SupabaseChat.sendCallSignal(
                            active.accessToken, callId, chatId, userId, peerId,
                            if (incomingCall) "missed" else "cancel"
                        )
                        SupabaseChat.finishCallHistory(active.accessToken, callId, "missed", 0L)
                    }
                    delay(1200)
                    clearActiveCall()
                    break
                }
                if (ended) {
                    delay(1200)
                    clearActiveCall()
                    break
                }
                delay(800)
            }
        } finally {
            engine.close()
            if (callEngine === engine) callEngine = null
        }
    }

    LaunchedEffect(activeCallId, callAccepted, page, activeGroupCall) {
        if (!activeGroupCall || page != "call" || !callAccepted) return@LaunchedEffect
        val active = session ?: return@LaunchedEffect
        val callId = activeCallId ?: return@LaunchedEffect
        val chatId = activeCallChatId ?: return@LaunchedEffect
        val memberNamesResult = withContext(Dispatchers.IO) { SupabaseChat.listGroupMembers(active.accessToken, chatId) }
        if (memberNamesResult.success) memberNamesResult.value.orEmpty().forEach { member ->
            groupMemberNames[member.userId] = member.displayName.ifBlank { member.username }
        }
        val engine = GroupCallMeshEngine(
            context = context,
            sendSignal = { peerId, type, payload ->
                scope.launch {
                    val sent = withContext(Dispatchers.IO) { SupabaseChat.sendCallSignal(active.accessToken, callId, chatId, userId, peerId, type, payload) }
                    if (!sent.success) callStatus = sent.message
                }
            },
            onPeerState = { peerId, state ->
                if (peerId.isNotBlank()) groupPeerStates[peerId] = state
                if (groupPeerStates.values.any { it == "Подключён" } && !callWasConnected) {
                    callWasConnected = true; callStartedAtMillis = System.currentTimeMillis()
                    callStatus = "Групповой звонок: есть подключённые участники"
                } else if (state.startsWith("Ошибка") || state.startsWith("Не удалось")) callStatus = state
            },
            onRemoteVideo = { peerId, track ->
                if (track == null) groupRemoteTracks.remove(peerId) else groupRemoteTracks[peerId] = track
                remoteVideoTrack = groupRemoteTracks.values.firstOrNull()
            },
            configuredIceServers = withContext(Dispatchers.IO) { NexTurnConfig.load(active.accessToken) }
        )
        groupCallEngine = engine
        engine.start(activeCallVideo)
        engine.setMicrophoneEnabled(callMicrophoneEnabled); engine.setCameraEnabled(callCameraEnabled)
        val seenSignals = mutableSetOf<String>()
        try {
            while (page == "call" && activeCallId == callId && activeGroupCall) {
                val participantsResult = withContext(Dispatchers.IO) { SupabaseChat.loadGroupCallParticipants(active.accessToken, callId) }
                if (participantsResult.success) {
                    val participants = participantsResult.value.orEmpty()
                    groupCallParticipants = participants
                    val joined = participants.filter { it.status == "joined" }.map { it.userId }.filter { it != userId }
                    joined.forEach { peerId ->
                        engine.addPeer(peerId, userId < peerId)
                        if (groupPeerStates[peerId] == null) groupPeerStates[peerId] = "Подключаемся…"
                    }
                    val activePeers = joined.toSet()
                    groupPeerStates.keys.toList().filter { it !in activePeers }.forEach { peerId ->
                        engine.removePeer(peerId); groupPeerStates.remove(peerId); groupRemoteTracks.remove(peerId)
                    }
                    if (participants.count { it.status == "joined" } >= 2) {
                        withContext(Dispatchers.IO) { SupabaseChat.updateGroupCallSession(active.accessToken, callId, "ongoing", 0L) }
                    }
                    if (participants.isNotEmpty() && participants.all { it.status in setOf("left", "declined", "missed") }) {
                        callStatus = "Все участники покинули звонок."
                        withContext(Dispatchers.IO) { SupabaseChat.updateGroupCallSession(active.accessToken, callId, "completed", 0L) }
                        delay(900); clearActiveCall(); break
                    }
                } else callStatus = participantsResult.message
                val signals = withContext(Dispatchers.IO) { SupabaseChat.loadCallSignals(active.accessToken, callId) }
                signals.value.orEmpty().forEach { signal ->
                    if (signal.id !in seenSignals && signal.toUserId == userId && signal.fromUserId != userId) {
                        seenSignals.add(signal.id)
                        when (signal.signalType) {
                            "offer", "answer", "ice" -> engine.handleSignal(signal.fromUserId, signal.signalType, signal.payload)
                            "left", "hangup" -> {
                                engine.removePeer(signal.fromUserId)
                                groupPeerStates[signal.fromUserId] = "Участник отключился"
                            }
                        }
                    }
                }
                delay(1200L)
            }
        } finally {
            engine.close()
            if (groupCallEngine === engine) groupCallEngine = null
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Accent, secondary = Cyan, background = Bg, surface = Panel,
        onBackground = Color.White, onSurface = Color.White
    )) {
        Box(Modifier.fillMaxSize().background(Bg)) {
            Box(Modifier.fillMaxWidth().height(250.dp).background(
                Brush.verticalGradient(listOf(Color(0xFF075A78).copy(alpha = .45f), Bg.copy(alpha = 0f)))
            ))
            when (page) {
                "login" -> LoginScreen(
                    email, { email = it }, password, { password = it },
                    isRegister, { isRegister = it }, busy, notice,
                    onForgotPassword = {
                        val cleanEmail = email.trim()
                        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
                            notice = "Сначала введи адрес электронной почты."
                        } else {
                            val recoveryUrl = "https://nexchat-web-162f.onrender.com/?mode=request-reset"
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(recoveryUrl)))
                            }.onFailure {
                                notice = "Не удалось открыть страницу восстановления. Попробуй ещё раз."
                            }
                        }
                    }
                ) {
                    val cleanEmail = email.trim()
                    if (!android.util.Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
                        notice = "Введи корректный адрес электронной почты."
                    } else if (isRegister && password.length < 8) {
                        notice = "Пароль при регистрации должен содержать минимум 8 символов."
                    } else if (password.isBlank()) {
                        notice = "Введи пароль."
                    } else if (isRegister) {
                        val signupUrl = "https://nexchat-web-162f.onrender.com/?mode=register"
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(signupUrl)))
                        }.onFailure {
                            notice = "Не удалось открыть безопасную регистрацию. Попробуй ещё раз."
                        }
                    } else {
                        busy = true
                        notice = ""
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                SupabaseAuth.signIn(cleanEmail, password)
                            }
                            if (result.success && result.session != null) {
                                val active = result.session
                                val me = withContext(Dispatchers.IO) { SupabaseChat.currentUser(active.accessToken) }
                                if (me.success && me.value != null) {
                                    withContext(Dispatchers.IO) { SessionStore.save(context, active) }
                                    NexBackgroundService.start(context)
                    NexUnifiedPushManager.registerIfAvailable(context)
                                    session = active
                                    SupabaseChat.setAccessToken(active.accessToken)
                                    userId = me.value.id
                                    notice = ""
                                    page = "home"
                                    val list = withContext(Dispatchers.IO) {
                                        SupabaseChat.listChats(active.accessToken, me.value.id)
                                    }
                                    if (list.success) chats = visibleChats(list.value.orEmpty())
                                    else notice = list.message
                                } else notice = me.message
                            } else notice = result.message
                            busy = false
                        }
                    }
                }
                "home" -> HomeScreen(
                    chats = chats,
                    onNewChat = { searchText = ""; foundUsers = emptyList(); searchNotice = ""; page = "users" },
                    onNewGroup = { groupTitle = ""; groupUsernames = ""; groupNotice = ""; page = "group_create" },
                    onOpenChat = { selectedChat = it; messages = emptyList(); loadingOlderMessages = false; noOlderMessages = false; page = "chat" },
                    onCalls = { page = "calls" },
                    onCommunities = { page = "communities" },
                    onStories = { page = "stories" },
                    onSetChatOrganization = { chat, archived, folder ->
                        val active = session
                        if (active != null) scope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                SupabaseChat.saveChatOrganization(active.accessToken, userId, chat.id, archived, folder)
                            }
                            if (saved.success) {
                                val refreshed = withContext(Dispatchers.IO) { SupabaseChat.listChats(active.accessToken, userId) }
                                if (refreshed.success) chats = visibleChats(refreshed.value.orEmpty())
                            } else notice = saved.message
                        }
                    },
                    onSetChatNotifications = { chat, enabled ->
                        val active = session
                        if (active != null) scope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                SupabaseChat.saveChatNotifications(active.accessToken, userId, chat.id, enabled)
                            }
                            if (saved.success) {
                                val refreshed = withContext(Dispatchers.IO) { SupabaseChat.listChats(active.accessToken, userId) }
                                if (refreshed.success) chats = visibleChats(refreshed.value.orEmpty())
                            } else notice = saved.message
                        }
                    },
                    onProfile = {
                        page = "profile"
                        profileNotice = ""
                        profileBusy = true
                        scope.launch {
                            val active = session
                            if (active != null) {
                                val result = withContext(Dispatchers.IO) {
                                    SupabaseChat.getMyProfile(active.accessToken, userId)
                                }
                                if (result.success && result.value != null) {
                                    profileUsername = result.value.username
                                    profileDisplayName = result.value.displayName
                                    profileAvatarPath = result.value.avatarPath
                                    profileBadgeLabel = result.value.badgeLabel
                                    profileBadgePlatform = result.value.badgePlatform
                                    val adminCheck = withContext(Dispatchers.IO) { SupabaseChat.adminIsCurrentUser(active.accessToken) }
                                    isAdminUser = adminCheck.success && adminCheck.value == true
                                    if (isAdminUser) {
                                        val passwordCheck = withContext(Dispatchers.IO) { SupabaseChat.adminPasswordIsSet(active.accessToken) }
                                        adminPasswordSet = passwordCheck.success && passwordCheck.value == true
                                    } else {
                                        adminPasswordSet = false
                                        adminPassword = ""
                                    }
                                    profileAvatarUrl = result.value.avatarPath?.let { path ->
                                        withContext(Dispatchers.IO) {
                                            SupabaseChat.createAvatarSignedUrl(active.accessToken, path)
                                        }.value
                                    }
                                } else profileNotice = result.message
                            }
                            profileBusy = false
                        }
                    }
                )

                "admin" -> AdminScreen(
                    passwordSet = adminPasswordSet, adminPassword = adminPassword,
                    profiles = adminProfiles, search = adminSearch, notice = adminNotice, busy = adminBusy,
                    onSearchChange = { adminSearch = it },
                    onSetPassword = { newPassword ->
                        val active = session
                        if (active != null) scope.launch {
                            adminBusy = true
                            val result = withContext(Dispatchers.IO) { SupabaseChat.adminSetPassword(active.accessToken, newPassword) }
                            if (result.success) {
                                adminPassword = newPassword; adminPasswordSet = true
                                val loaded = withContext(Dispatchers.IO) { SupabaseChat.adminListProfiles(active.accessToken, newPassword, adminSearch) }
                                if (loaded.success) adminProfiles = loaded.value.orEmpty() else adminNotice = loaded.message
                            } else adminNotice = result.message
                            adminBusy = false
                        }
                    },
                    onLogin = { enteredPassword ->
                        val active = session
                        if (active != null) scope.launch {
                            adminBusy = true
                            val loaded = withContext(Dispatchers.IO) { SupabaseChat.adminListProfiles(active.accessToken, enteredPassword, adminSearch) }
                            if (loaded.success) { adminPassword = enteredPassword; adminProfiles = loaded.value.orEmpty(); adminNotice = "" }
                            else { adminPassword = ""; adminNotice = loaded.message }
                            adminBusy = false
                        }
                    },
                    onSearch = {
                        val active = session
                        if (active != null && adminPassword.isNotBlank()) scope.launch {
                            adminBusy = true
                            val loaded = withContext(Dispatchers.IO) { SupabaseChat.adminListProfiles(active.accessToken, adminPassword, adminSearch) }
                            if (loaded.success) adminProfiles = loaded.value.orEmpty() else adminNotice = loaded.message
                            adminBusy = false
                        }
                    },
                    onSaveBadge = { target, type, label, platform ->
                        val active = session
                        if (active != null && adminPassword.isNotBlank()) scope.launch {
                            adminBusy = true
                            val saved = withContext(Dispatchers.IO) { SupabaseChat.adminSetProfileBadge(active.accessToken, adminPassword, target.id, type, label, platform) }
                            if (saved.success) {
                                val loaded = withContext(Dispatchers.IO) { SupabaseChat.adminListProfiles(active.accessToken, adminPassword, adminSearch) }
                                if (loaded.success) adminProfiles = loaded.value.orEmpty() else adminNotice = loaded.message
                                if (target.id == userId) { profileBadgeLabel = label; profileBadgePlatform = platform }
                                adminNotice = "Изменения сохранены."
                            } else adminNotice = saved.message
                            adminBusy = false
                        }
                    },
                    onBack = { page = "profile" }
                )
                "stories" -> StoriesScreen(
                    stories = stories,
                    contacts = chats.filter { !it.isGroup && !it.peerUserId.isNullOrBlank() }.distinctBy { it.peerUserId },
                    currentUserId = userId,
                    accessToken = session?.accessToken.orEmpty(),
                    notice = notice,
                    onBack = { page = "home" },
                    onRefresh = {
                        scope.launch {
                            val loaded = withContext(Dispatchers.IO) { SupabaseChat.listStories(session!!.accessToken) }
                            if (loaded.success) stories = loaded.value.orEmpty() else notice = loaded.message
                        }
                    },
                    onPublish = { uri, audience, selectedIds, caption ->
                        val active = session
                        if (active == null) notice = "Сначала войди в аккаунт."
                        else scope.launch {
                            notice = "Загружаю историю…"
                            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                            val name = runCatching {
                                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                                    val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                    if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else "story"
                                } ?: "story"
                            }.getOrDefault("story")
                            val storyId = UUID.randomUUID().toString()
                            val uploaded = withContext(Dispatchers.IO) {
                                SupabaseChat.uploadStoryMedia(active.accessToken, userId, storyId, context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Не удалось открыть файл."), mime, name)
                            }
                            if (uploaded.success && uploaded.value != null) {
                                val saved = withContext(Dispatchers.IO) {
                                    SupabaseChat.createStory(active.accessToken, storyId, userId, uploaded.value!!, mime, caption, audience, selectedIds)
                                }
                                if (saved.success) {
                                    val loaded = withContext(Dispatchers.IO) { SupabaseChat.listStories(active.accessToken) }
                                    if (loaded.success) stories = loaded.value.orEmpty()
                                    notice = "История опубликована."
                                } else notice = saved.message
                            } else notice = uploaded.message
                        }
                    },
                    onDelete = { story ->
                        val active = session
                        if (active != null) scope.launch {
                            val result = withContext(Dispatchers.IO) { SupabaseChat.deleteStory(active.accessToken, story) }
                            notice = if (result.success) "История удалена." else result.message
                            val loaded = withContext(Dispatchers.IO) { SupabaseChat.listStories(active.accessToken) }
                            if (loaded.success) stories = loaded.value.orEmpty()
                        }
                    },
                    onSaveCloseFriends = { ids ->
                        val active = session
                        if (active != null) scope.launch {
                            val result = withContext(Dispatchers.IO) { SupabaseChat.replaceStoryCloseFriends(active.accessToken, userId, ids) }
                            notice = if (result.success) "Список близких друзей сохранён." else result.message
                        }
                    },
                    onReact = { story, emoji ->
                        val active = session
                        if (active != null) scope.launch {
                            val result = withContext(Dispatchers.IO) { SupabaseChat.reactToStory(active.accessToken, story.id, userId, emoji) }
                            if (!result.success) notice = result.message
                        }
                    }
                )
                "group_create" -> GroupCreateScreen(
                    title = groupTitle, onTitle = { groupTitle = it },
                    usernames = groupUsernames, onUsernames = { groupUsernames = it },
                    notice = groupNotice, busy = groupBusy,
                    onCreate = {
                        val active = session
                        val cleanTitle = groupTitle.trim()
                        val names = groupUsernames.split(',', '\n', ';').map { it.trim().removePrefix("@") }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }
                        if (active == null) {
                            groupNotice = "Нужно войти в аккаунт."
                        } else if (cleanTitle.isBlank()) {
                            groupNotice = "Укажи название группы."
                        } else {
                            groupBusy = true
                            groupNotice = ""
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    SupabaseChat.createGroupChat(active.accessToken, cleanTitle, names)
                                }
                                if (result.success && result.value != null) {
                                    val group = NexChat(result.value, cleanTitle, true, "")
                                    selectedChat = group
                                    messages = emptyList()
                                    page = "chat"
                                    reloadChats()
                                } else groupNotice = result.message
                                groupBusy = false
                            }
                        }
                    },
                    onBack = { page = "home" }
                )
                "users" -> UserSearchScreen(
                    query = searchText, onQuery = { searchText = it },
                    users = foundUsers, message = searchNotice, busy = searchBusy,
                    onSearch = {
                        if (searchText.trim().isEmpty()) {
                            searchNotice = "Введи имя или ник для поиска."
                        } else {
                            searchBusy = true
                            searchNotice = ""
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    SupabaseChat.findUsers(session!!.accessToken, searchText)
                                }
                                foundUsers = result.value.orEmpty()
                                searchNotice = if (result.success && foundUsers.isEmpty()) "Никого не найдено." else result.message
                                searchBusy = false
                            }
                        }
                    },
                    onSelect = { username ->
                        searchBusy = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                SupabaseChat.createDirectChat(session!!.accessToken, username)
                            }
                            if (result.success && result.value != null) {
                                val chat = NexChat(result.value, username, false, "")
                                selectedChat = chat
                                messages = emptyList()
                                page = "chat"
                            } else searchNotice = result.message
                            searchBusy = false
                        }
                    },
                    onBack = { page = "home" }
                )
                "group_manage" -> {
                    val active = session
                    val group = selectedChat
                    if (active != null && group != null && group.isGroup) {
                        GroupManageScreen(
                            group = group, members = groupMembers,
                            inviteUsername = groupInviteUsername,
                            onInviteUsername = { groupInviteUsername = it },
                            notice = groupManageNotice, busy = groupManageBusy,
                            currentUserId = userId,
                            onInvite = {
                                val name = groupInviteUsername.trim().removePrefix("@")
                                if (name.isBlank()) groupManageNotice = "Введи ник пользователя."
                                else {
                                    groupManageBusy = true
                                    groupManageNotice = ""
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            SupabaseChat.addGroupMember(active.accessToken, group.id, name)
                                        }
                                        if (result.success) {
                                            groupInviteUsername = ""
                                            val updated = withContext(Dispatchers.IO) { SupabaseChat.listGroupMembers(active.accessToken, group.id) }
                                            if (updated.success) groupMembers = updated.value.orEmpty() else groupManageNotice = updated.message
                                        } else groupManageNotice = result.message
                                        groupManageBusy = false
                                    }
                                }
                            },
                            onDeleteGroup = {
                                groupManageBusy = true
                                groupManageNotice = ""
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        SupabaseChat.deleteGroupChat(active.accessToken, group.id)
                                    }
                                    if (result.success) {
                                        selectedChat = null
                                        messages = emptyList()
                                        groupMembers = emptyList()
                                        page = "home"
                                        reloadChats()
                                    } else groupManageNotice = result.message
                                    groupManageBusy = false
                                }
                            },
                            onRemove = { member ->
                                groupManageBusy = true
                                groupManageNotice = ""
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        SupabaseChat.removeGroupMember(active.accessToken, group.id, member.userId)
                                    }
                                    if (result.success) {
                                        val updated = withContext(Dispatchers.IO) { SupabaseChat.listGroupMembers(active.accessToken, group.id) }
                                        if (updated.success) groupMembers = updated.value.orEmpty() else groupManageNotice = updated.message
                                    } else groupManageNotice = result.message
                                    groupManageBusy = false
                                }
                            },
                            onBack = { page = "chat" }
                        )
                    }
                }
                "chat" -> {
                    val active = session
                    val chat = selectedChat
                    if (active != null && chat != null) {
                        LaunchedEffect(chat.id, active.accessToken) {
                            messages = emptyList()
                            noOlderMessages = false
                            loadingOlderMessages = false

                            // Load messages before secondary call-history metadata.
                            val initial = withContext(Dispatchers.IO) {
                                SupabaseChat.loadMessages(active.accessToken, chat.id)
                            }
                            if (initial.success) messages = initial.value.orEmpty()
                            else notice = initial.message

                            val history = withContext(Dispatchers.IO) {
                                SupabaseChat.loadCallHistory(active.accessToken, userId, chat.id)
                            }
                            if (history.success) chatCallHistory = history.value.orEmpty()

                            // Faster updates in healthy conditions, with backoff on API/network errors.
                            var nextPollDelay = 1_200L
                            while (true) {
                                val latest = currentMessages.lastOrNull()
                                val result = withContext(Dispatchers.IO) {
                                    if (latest != null) SupabaseChat.loadNewMessages(active.accessToken, chat.id, latest)
                                    else SupabaseChat.loadMessages(active.accessToken, chat.id)
                                }
                                if (result.success) {
                                    nextPollDelay = 1_200L
                                    val incoming = result.value.orEmpty()
                                    if (incoming.isNotEmpty()) {
                                        messages = (currentMessages + incoming).distinctBy { it.id }
                                            .sortedWith(compareBy<NexMessage> { it.createdAt }.thenBy { it.id })
                                    }
                                } else {
                                    nextPollDelay = 3_500L
                                }
                                delay(nextPollDelay)
                            }
                        }
                        ChatScreen(
                            chat = chat, messages = messages, callHistory = chatCallHistory,
                            currentUserId = userId, accessToken = active.accessToken,
                            callNotice = callNotice,
                            draft = draft, onDraft = { draft = it }, silentSendEnabled = silentSendEnabled, onToggleSilentSend = { silentSendEnabled = !silentSendEnabled }, replyingToMessage = replyingToMessage, onReplyMessage = { replyingToMessage = it }, availableChats = chats, sendingMessage = sendingMessage,
                            loadingOlderMessages = loadingOlderMessages,
                            noOlderMessages = noOlderMessages,
                            onLoadOlder = {
                                if (!loadingOlderMessages && !noOlderMessages) scope.launch {
                                    loadingOlderMessages = true
                                    try {
                                        val before = messages.size
                                        val older = withContext(Dispatchers.IO) {
                                            SupabaseChat.loadMessages(active.accessToken, chat.id, before, messages.firstOrNull())
                                        }
                                        if (older.success) {
                                            val page = older.value.orEmpty()
                                            messages = (page + messages).distinctBy { it.id }.sortedWith(compareBy<NexMessage> { it.createdAt }.thenBy { it.id })
                                            if (page.isEmpty()) noOlderMessages = true
                                        } else notice = older.message
                                    } finally {
                                        loadingOlderMessages = false
                                    }
                                }
                            },
                            onAudioCall = { startDirectCall(chat, false) },
                            onVideoCall = { startDirectCall(chat, true) },
                            onDeleteMessage = { message ->
                                scope.launch {
                                    val deleted = withContext(Dispatchers.IO) {
                                        SupabaseChat.deleteMessage(active.accessToken, chat.id, message)
                                    }
                                    if (deleted.success) {
                                        messages = messages.filterNot { it.id == message.id }
                                        notice = "Сообщение удалено у всех участников."
                                    } else {
                                        notice = deleted.message.ifBlank { "Не удалось удалить сообщение." }
                                    }
                                }
                            },
                            onHideMessage = { message ->
                                scope.launch {
                                    val hidden = withContext(Dispatchers.IO) {
                                        SupabaseChat.hideMessagesForMe(active.accessToken, currentUserId, listOf(message.id))
                                    }
                                    if (hidden.success) {
                                        messages = messages.filterNot { it.id == message.id }
                                        notice = "Сообщение скрыто только у вас."
                                    } else {
                                        notice = hidden.message.ifBlank { "Не удалось скрыть сообщение." }
                                    }
                                }
                            },
                            onOpenAttachment = { message ->
                                val objectPath = message.attachmentPath
                                if (objectPath.isNullOrBlank()) notice = "У этого сообщения нет файла."
                                else scope.launch {
                                    val signed = withContext(Dispatchers.IO) { SupabaseChat.createChatMediaSignedUrl(active.accessToken, objectPath) }
                                    if (signed.success && !signed.value.isNullOrBlank()) {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(signed.value))) }
                                            .onFailure { notice = "Не удалось открыть вложение на устройстве." }
                                    } else notice = signed.message
                                }
                            },
                            onVoiceReady = { voiceFile, onComplete ->
                                scope.launch {
                                    notice = "Отправляю голосовое сообщение…"
                                    val resultMessage = try {
                                        val size = voiceFile.length()
                                        if (size <= 0L || size > 50L * 1024 * 1024) {
                                            "Голосовое сообщение должно быть не больше 50 МБ."
                                        } else {
                                            val uploaded = withContext(Dispatchers.IO) {
                                                SupabaseChat.uploadChatMedia(
                                                    active.accessToken, chat.id, userId,
                                                    voiceFile.inputStream(), size, voiceFile.name, "audio/mp4"
                                                )
                                            }
                                            if (!uploaded.success || uploaded.value == null) {
                                                uploaded.message.ifBlank { "Не удалось загрузить голосовое сообщение." }
                                            } else {
                                                val sent = withContext(Dispatchers.IO) {
                                                    SupabaseChat.sendAttachment(active.accessToken, chat.id, userId, uploaded.value, voiceFile.name, "audio/mp4", size)
                                                }
                                                if (sent.success && sent.value != null) {
                                                    messages = (messages + sent.value).distinctBy { it.id }
                                                        .sortedWith(compareBy<NexMessage> { it.createdAt }.thenBy { it.id })
                                                    "Голосовое сообщение отправлено."
                                                } else sent.message.ifBlank { "Не удалось отправить голосовое сообщение." }
                                            }
                                        }
                                    } catch (failure: Exception) {
                                        failure.message?.takeIf { it.isNotBlank() } ?: "Не удалось отправить голосовое сообщение."
                                    } finally {
                                        withContext(Dispatchers.IO) { voiceFile.delete() }
                                    }
                                    notice = resultMessage
                                    onComplete(resultMessage)
                                    if (resultMessage.endsWith("отправлено.")) {
                                        delay(2500)
                                        if (notice == resultMessage) notice = ""
                                        onComplete("")
                                    }
                                }
                            },
                            onAttach = { uri ->
                                val resolver = context.contentResolver
                                var fileName = "attachment"
                                var fileSize = -1L
                                runCatching {
                                    resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                                        if (cursor.moveToFirst()) {
                                            val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                            val sizeIndex = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                                            if (nameIndex >= 0) fileName = cursor.getString(nameIndex)?.takeIf { it.isNotBlank() } ?: fileName
                                            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) fileSize = cursor.getLong(sizeIndex)
                                        }
                                    }
                                }
                                val originalMime = resolver.getType(uri) ?: "application/octet-stream"
                                scope.launch {
                                    var optimizedFile: File? = null
                                    try {
                                        var uploadName = fileName
                                        var uploadMime = originalMime
                                        var uploadSize = fileSize
                                        notice = if (originalMime.startsWith("video/") && fileSize > 50L * 1024 * 1024) "Сжимаю большое видео…" else if (originalMime.startsWith("video/")) "Загружаю видео…" else "Загружаю вложение…"
                                        val input: java.io.InputStream
                                        // Do not re-encode videos that already fit the upload limit.
                                        // Transcoding every clip caused long preparation times even for small files.
                                        if (originalMime.startsWith("video/") && fileSize > 50L * 1024 * 1024) {
                                            val optimized = withContext(Dispatchers.Main) { compressVideoForChat(context, uri) }
                                            optimizedFile = optimized
                                            uploadName = fileName.substringBeforeLast('.', fileName) + ".mp4"
                                            uploadMime = "video/mp4"
                                            uploadSize = optimized.length()
                                            input = optimized.inputStream()
                                            notice = "Отправляю оптимизированное видео…"
                                        } else {
                                            input = resolver.openInputStream(uri)
                                                ?: throw java.io.IOException("Не удалось открыть выбранный файл.")
                                        }
                                        if (uploadSize > 50L * 1024 * 1024) {
                                            notice = "Файл больше 50 МБ даже после оптимизации."
                                        } else {
                                            val uploaded = withContext(Dispatchers.IO) {
                                                input.use { SupabaseChat.uploadChatMedia(active.accessToken, chat.id, userId, it, uploadSize, uploadName, uploadMime) }
                                            }
                                            if (uploaded.success && uploaded.value != null) {
                                                val sent = withContext(Dispatchers.IO) {
                                                    SupabaseChat.sendAttachment(active.accessToken, chat.id, userId, uploaded.value, uploadName, uploadMime, uploadSize.coerceAtLeast(0L))
                                                }
                                                if (sent.success && sent.value != null) {
                                                    messages = (messages + sent.value).distinctBy { it.id }.sortedWith(compareBy<NexMessage> { it.createdAt }.thenBy { it.id })
                                                    notice = if (uploadMime.startsWith("video/")) "Видео отправлено." else "Вложение отправлено."
                                                if (uploadMime.startsWith("video/")) {
                                                    delay(2500)
                                                    if (notice == "Видео отправлено.") notice = ""
                                                }
                                                } else notice = sent.message
                                            } else notice = uploaded.message
                                        }
                                    } catch (error: Exception) {
                                        notice = error.message ?: "Не удалось подготовить вложение."
                                    } finally {
                                        optimizedFile?.delete()
                                    }
                                }
                            },
                            onManage = if (chat.isGroup) ({
                                page = "group_manage"
                                groupManageNotice = ""
                                groupInviteUsername = ""
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) { SupabaseChat.listGroupMembers(active.accessToken, chat.id) }
                                    if (result.success) groupMembers = result.value.orEmpty() else groupManageNotice = result.message
                                }
                            }) else null,
                            onSend = {
                                val text = draft.trim()
                                if (text.isNotEmpty() && !sendingMessage) {
                                    sendingMessage = true
                                    scope.launch {
                                        try {
                                            val result = withContext(Dispatchers.IO) {
                                                SupabaseChat.sendMessage(active.accessToken, chat.id, userId, text, replyingToMessage?.id, silentSendEnabled)
                                            }
                                            if (!result.success) {
                                                // Не очищаем поле: пользователь сможет исправить или повторить отправку.
                                                notice = result.message
                                            } else {
                                                // Не стираем текст, который пользователь мог набрать,
                                                // пока предыдущая отправка выполнялась.
                                                if (draft.trim() == text) draft = ""
                                                silentSendEnabled = false
                                                replyingToMessage = null
                                                withContext(Dispatchers.IO) { SupabaseChat.deleteChatDraft(active.accessToken, chat.id, userId) }
                                                notice = ""
                                                // Сразу показываем подтверждённое сервером сообщение — не ждём следующего опроса.
                                                result.value?.let { sentMessage ->
                                                    messages = (messages + sentMessage)
                                                        .distinctBy { it.id }
                                                        .sortedWith(compareBy<NexMessage> { it.createdAt }.thenBy { it.id })
                                                }
                                            }
                                        } finally {
                                            sendingMessage = false
                                        }
                                    }
                                }
                            },
                            onBack = { page = "home"; notice = "" }
                        )
                    }
                }
                "communities" -> {
                    val active = session
                    if (active != null) CommunityHubScreen(
                        accessToken = active.accessToken,
                        userId = userId,
                        onBack = { page = "home" }
                    )
                }
                "calls" -> {
                    val active = session
                    if (active != null) {
                        LaunchedEffect(active.accessToken, userId) {
                            val result = withContext(Dispatchers.IO) { SupabaseChat.loadCallHistory(active.accessToken, userId) }
                            if (result.success) callHistory = result.value.orEmpty()
                        }
                        CallHistoryScreen(history = callHistory, chats = chats, currentUserId = userId,
                            onBack = { page = "home" },
                            onOpenChat = { chat -> selectedChat = chat; page = "chat" },
                            onCallBack = { chat, video -> startDirectCall(chat, video) })
                    }
                }
                "call" -> {
                    val activeId = activeCallId
                    if (activeId != null) {
                        CallScreen(
                            title = activeCallTitle,
                            video = activeCallVideo,
                            incoming = incomingCall && !callAccepted,
                            accepted = callAccepted,
                            status = callStatus,
                             groupCall = activeGroupCall,
                             currentUserId = userId,
                             groupParticipants = groupCallParticipants,
                             groupPeerStates = groupPeerStates.toMap(),
                             groupMemberNames = groupMemberNames.toMap(),
                             groupRemoteTracks = groupRemoteTracks.toMap(),
                            remoteVideoTrack = remoteVideoTrack,
                            eglContext = if (activeGroupCall) groupCallEngine?.eglContext else callEngine?.eglContext,
                            microphoneEnabled = callMicrophoneEnabled,
                            cameraEnabled = callCameraEnabled,
                            loudspeakerEnabled = callLoudspeakerEnabled,
                            onToggleMicrophone = {
                                callMicrophoneEnabled = !callMicrophoneEnabled
                                callEngine?.setMicrophoneEnabled(callMicrophoneEnabled)
                                groupCallEngine?.setMicrophoneEnabled(callMicrophoneEnabled)
                            },
                            onToggleCamera = {
                                callCameraEnabled = !callCameraEnabled
                                callEngine?.setCameraEnabled(callCameraEnabled)
                                groupCallEngine?.setCameraEnabled(callCameraEnabled)
                            },
                            onToggleLoudspeaker = {
                                callLoudspeakerEnabled = !callLoudspeakerEnabled
                                callEngine?.setLoudspeakerEnabled(callLoudspeakerEnabled)
                                groupCallEngine?.setLoudspeakerEnabled(callLoudspeakerEnabled)
                            },
                            onAccept = {
                                callAccepted = true
                                callWasConnected = false
                                callStartedAtMillis = 0L
                                callMicrophoneEnabled = true
                                callCameraEnabled = true
                                callStatus = "Подключаемся…"
                                val active = session
                                if (active != null) scope.launch(Dispatchers.IO) {
                                    if (activeGroupCall) SupabaseChat.updateGroupCallParticipant(active.accessToken, activeId, userId, "joined")
                                    else SupabaseChat.updateCallHistoryStatus(active.accessToken, activeId, "ongoing")
                                }
                            },
                            onReject = {
                                val active = session
                                val chatId = activeCallChatId
                                val peerId = activeCallPeerId
                                if (active != null && chatId != null) {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            if (activeGroupCall) {
                                                SupabaseChat.updateGroupCallParticipant(active.accessToken, activeId, userId, "declined")
                                                if (peerId != null) SupabaseChat.sendCallSignal(active.accessToken, activeId, chatId, userId, peerId, "decline")
                                            } else if (peerId != null) {
                                                SupabaseChat.sendCallSignal(active.accessToken, activeId, chatId, userId, peerId, "reject")
                                                SupabaseChat.finishCallHistory(active.accessToken, activeId, "rejected", 0)
                                            }
                                            callHistory = SupabaseChat.loadCallHistory(active.accessToken, userId).value.orEmpty()
                                            chatCallHistory = SupabaseChat.loadCallHistory(active.accessToken, userId, chatId).value.orEmpty()
                                        }
                                    }
                                }
                                clearActiveCall()
                            },
                            onHangup = {
                                val active = session
                                val chatId = activeCallChatId
                                val peerId = activeCallPeerId
                                val finalStatus = if (callWasConnected) "completed" else "cancelled"
                                val duration = if (callWasConnected) ((System.currentTimeMillis() - callStartedAtMillis) / 1000L).coerceAtLeast(0) else 0L
                                if (active != null && chatId != null) {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            if (activeGroupCall) {
                                                val latestParticipants = SupabaseChat.loadGroupCallParticipants(active.accessToken, activeId)
                                                    .value.orEmpty().ifEmpty { groupCallParticipants }
                                                SupabaseChat.updateGroupCallParticipant(active.accessToken, activeId, userId, "left")
                                                latestParticipants.filter { it.userId != userId && it.status == "joined" }.forEach { participant ->
                                                    SupabaseChat.sendCallSignal(active.accessToken, activeId, chatId, userId, participant.userId, "left")
                                                }
                                                latestParticipants.filter { it.userId != userId && it.status in setOf("invited", "ringing") }.forEach { participant ->
                                                    SupabaseChat.updateGroupCallParticipant(active.accessToken, activeId, participant.userId, "missed")
                                                    SupabaseChat.sendCallSignal(active.accessToken, activeId, chatId, userId, participant.userId, "cancel")
                                                }
                                                val remainingJoined = latestParticipants.count { it.userId != userId && it.status == "joined" }
                                                if (remainingJoined == 0) SupabaseChat.updateGroupCallSession(active.accessToken, activeId, if (callWasConnected) "completed" else "cancelled", duration)
                                            } else if (peerId != null) {
                                                SupabaseChat.sendCallSignal(active.accessToken, activeId, chatId, userId, peerId, if (callWasConnected) "hangup" else "cancel")
                                                SupabaseChat.finishCallHistory(active.accessToken, activeId, finalStatus, duration)
                                            }
                                            callHistory = SupabaseChat.loadCallHistory(active.accessToken, userId).value.orEmpty()
                                            chatCallHistory = SupabaseChat.loadCallHistory(active.accessToken, userId, chatId).value.orEmpty()
                                        }
                                    }
                                }
                                clearActiveCall()
                            }
                        )
                    }
                }
                "profile" -> ProfileScreen(
                    email = session?.email.orEmpty(),
                    username = profileUsername,
                    onUsername = { profileUsername = it },
                    displayName = profileDisplayName,
                    avatarUrl = profileAvatarUrl,
                    badgeLabel = profileBadgeLabel,
                    badgePlatform = profileBadgePlatform,
                    isAdmin = isAdminUser,
                    onAdmin = { page = "admin"; adminNotice = ""; adminSearch = ""; adminProfiles = emptyList() },
                    onDisplayName = { profileDisplayName = it },
                    notice = profileNotice,
                    busy = profileBusy,
                    onPhotoSelected = { uri ->
                        val active = session
                        if (active != null) {
                            profileBusy = true
                            profileNotice = "Загружаю фотографию…"
                            scope.launch {
                                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                                if (mime !in listOf("image/jpeg", "image/png", "image/webp")) {
                                    profileNotice = "Выбери фото в формате JPG, PNG или WebP."
                                    profileBusy = false
                                    return@launch
                                }
                                val bytes = withContext(Dispatchers.IO) {
                                    runCatching {
                                        context.contentResolver.openInputStream(uri)?.use { input ->
                                            val output = java.io.ByteArrayOutputStream()
                                            val buffer = ByteArray(8192)
                                            var total = 0
                                            while (true) {
                                                val count = input.read(buffer)
                                                if (count < 0) break
                                                total += count
                                                if (total > 5 * 1024 * 1024) {
                                                    throw IllegalArgumentException("Фото должно быть не больше 5 МБ.")
                                                }
                                                output.write(buffer, 0, count)
                                            }
                                            output.toByteArray()
                                        }
                                    }.getOrNull()
                                }
                                if (bytes == null) {
                                    profileNotice = "Не удалось прочитать фото или его размер превышает 5 МБ."
                                } else {
                                    val uploaded = withContext(Dispatchers.IO) {
                                        SupabaseChat.uploadAvatar(active.accessToken, userId, bytes, mime)
                                    }
                                    if (uploaded.success && uploaded.value != null) {
                                        profileAvatarPath = uploaded.value
                                        val saved = withContext(Dispatchers.IO) {
                                            SupabaseChat.updateMyProfile(active.accessToken, userId, profileUsername, profileDisplayName, uploaded.value)
                                        }
                                        if (saved.success) {
                                            val signed = withContext(Dispatchers.IO) {
                                                SupabaseChat.createAvatarSignedUrl(active.accessToken, uploaded.value)
                                            }
                                            profileAvatarUrl = signed.value
                                            profileNotice = if (signed.success) "Фото профиля обновлено." else signed.message
                                        } else profileNotice = saved.message
                                    } else profileNotice = uploaded.message
                                }
                                profileBusy = false
                            }
                        }
                    },
                    onSave = {
                        val active = session
                        if (active != null) {
                            profileBusy = true
                            profileNotice = ""
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    SupabaseChat.updateMyProfile(
                                        active.accessToken, userId, profileUsername, profileDisplayName, profileAvatarPath
                                    )
                                }
                                if (result.success && result.value != null) {
                                    profileUsername = result.value.username
                                    profileDisplayName = result.value.displayName
                                    profileAvatarPath = result.value.avatarPath
                                    profileBadgeLabel = result.value.badgeLabel
                                    profileBadgePlatform = result.value.badgePlatform
                                    profileAvatarUrl = result.value.avatarPath?.let { path ->
                                        withContext(Dispatchers.IO) {
                                            SupabaseChat.createAvatarSignedUrl(active.accessToken, path)
                                        }.value
                                    }
                                    profileNotice = "Профиль сохранён."
                                } else profileNotice = result.message
                                profileBusy = false
                            }
                        }
                    },
                    onSignOutOtherSessions = {
                        val active = session
                        if (active == null) {
                            profileNotice = "Сессия не найдена. Войди снова."
                        } else {
                            profileBusy = true
                            profileNotice = "Завершаю сеансы на других устройствах…"
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    SupabaseAuth.signOutOtherSessions(active.accessToken)
                                }
                                profileNotice = if (result.success) {
                                    "Все остальные сеансы завершены. Это устройство осталось подключено."
                                } else result.message
                                profileBusy = false
                            }
                        }
                    },
                    onLogout = {
                        val tokenToRevoke = session?.accessToken
                        SessionStore.clear(context)
                        context.stopService(Intent(context, NexBackgroundService::class.java))
                        if (!tokenToRevoke.isNullOrBlank()) {
                            scope.launch(Dispatchers.IO) {
                                NexUnifiedPushManager.unregister(context, tokenToRevoke)
                                SupabaseAuth.signOut(tokenToRevoke)
                            }
                        }
                        session = null
                        SupabaseChat.clearAccessToken()
                        userId = ""
                        chats = emptyList()
                        selectedChat = null
                        page = "login"
                        notice = "Вы вышли из аккаунта."
                    },
                    onBack = { page = "home" }
                )
            }
        }
    }

    LaunchedEffect(page, session?.accessToken, userId) {
        if (page == "stories" && session != null && userId.isNotBlank()) {
            val loaded = withContext(Dispatchers.IO) { SupabaseChat.listStories(session!!.accessToken) }
            if (loaded.success) stories = loaded.value.orEmpty() else notice = loaded.message
        }
        if (page == "home" && session != null && userId.isNotBlank()) {
            while (true) {
                reloadChats()
                delay(5000)
            }
        }
    }
}



@Composable
private fun AdminScreen(
 passwordSet:Boolean,adminPassword:String,profiles:List<NexAdminProfile>,search:String,notice:String,busy:Boolean,
 onSearchChange:(String)->Unit,onSetPassword:(String)->Unit,onLogin:(String)->Unit,onSearch:()->Unit,
 onSaveBadge:(NexAdminProfile,String?,String?,String?)->Unit,onBack:()->Unit
){
 var password by remember { mutableStateOf("") };var repeat by remember { mutableStateOf("") }
 Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
  Row(verticalAlignment=Alignment.CenterVertically){IconButton(onClick=onBack){Icon(Icons.Default.ArrowBack,"Назад",tint=Color.White)};Text("Админ-панель",color=Color.White,fontSize=22.sp,fontWeight=FontWeight.Bold)}
  Text("NEXCHAT · Официальные статусы",color=Muted,fontSize=12.sp)
  if(!passwordSet){
   Text("Первоначальная настройка пароля владельца",color=Color.White,fontWeight=FontWeight.SemiBold)
   OutlinedTextField(password,{password=it},modifier=Modifier.fillMaxWidth(),label={Text("Новый пароль (минимум 12 символов)")},visualTransformation=PasswordVisualTransformation(),singleLine=true)
   OutlinedTextField(repeat,{repeat=it},modifier=Modifier.fillMaxWidth(),label={Text("Повтори пароль")},visualTransformation=PasswordVisualTransformation(),singleLine=true)
   GradientButton("Создать пароль",!busy&&password.length>=12&&password==repeat){onSetPassword(password)}
  }else if(adminPassword.isBlank()){
   OutlinedTextField(password,{password=it},modifier=Modifier.fillMaxWidth(),label={Text("Пароль администратора")},visualTransformation=PasswordVisualTransformation(),singleLine=true)
   GradientButton("Войти",!busy&&password.isNotBlank()){onLogin(password)}
  }else{
   OutlinedTextField(search,onSearchChange,modifier=Modifier.fillMaxWidth(),label={Text("Поиск по нику или имени")},singleLine=true)
   GradientButton(if(busy)"Загрузка…" else "Найти пользователей",!busy,onSearch)
   Text("Выбирай категорию галочки и подпись, которая будет видна в профиле.",color=Muted,fontSize=12.sp)
   profiles.forEach{p->AdminBadgeEditor(p,!busy){type,label,platform->onSaveBadge(p,type,label,platform)}}
  }
  if(notice.isNotBlank())Text(notice,color=if(notice.contains("сохран",true))Green else Color(0xFFFFC477),fontSize=12.sp)
  if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
 }
}
@Composable
private fun VerifiedBadge() {
    Box(
        modifier = Modifier
            .size(18.dp)
            .background(Color(0xFF2788FF), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "✓",
            color = Color.White,
            fontSize = 12.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Black
        )
    }
}

// This editor renders Compose UI and must remain a composable.
@Composable
private fun AdminBadgeEditor(profile:NexAdminProfile,enabled:Boolean,onSave:(String?,String?,String?)->Unit){
 var type by remember(profile.id,profile.badgeType){mutableStateOf(profile.badgeType.orEmpty())}
 var label by remember(profile.id,profile.badgeLabel){mutableStateOf(profile.badgeLabel.orEmpty())}
 var platform by remember(profile.id,profile.badgePlatform){mutableStateOf(profile.badgePlatform.orEmpty())}
 var expanded by remember{mutableStateOf(false)}
 val choices=listOf("" to "Без галочки","developer" to "Разработчик","blogger" to "Блогер","verified" to "Подтверждённый профиль","other" to "Другая отметка")
 Column(Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(18.dp)).padding(13.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
  Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(profile.displayName.ifBlank{profile.username},color=Color.White,fontWeight=FontWeight.SemiBold);Text("@${profile.username}",color=Muted,fontSize=11.sp)};if(!profile.badgeLabel.isNullOrBlank())VerifiedBadge()}
  Box{OutlinedButton(onClick={expanded=true},enabled=enabled,modifier=Modifier.fillMaxWidth()){Text(choices.firstOrNull{it.first==type}?.second?:"Выбрать статус")};DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){choices.forEach{(v,t)->DropdownMenuItem(text={Text(t)},onClick={type=v;expanded=false})}}}
  OutlinedTextField(label,{label=it.take(120)},modifier=Modifier.fillMaxWidth(),label={Text("Подпись рядом с галочкой")},enabled=enabled,singleLine=true)
  OutlinedTextField(platform,{platform=it.take(40)},modifier=Modifier.fillMaxWidth(),label={Text("Площадка, например YouTube")},enabled=enabled,singleLine=true)
  GradientButton("Сохранить отметку",enabled&&(type.isBlank()||label.trim().length>=3)){onSave(type.takeIf{it.isNotBlank()},label.trim().takeIf{type.isNotBlank()&&it.isNotBlank()},platform.trim().takeIf{it.isNotBlank()})}
 }
}

@Composable
private fun StoriesScreen(
    stories: List<NexStory>,
    contacts: List<NexChat>,
    currentUserId: String,
    accessToken: String,
    notice: String,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onPublish: (Uri, String, List<String>, String) -> Unit,
    onDelete: (NexStory) -> Unit,
    onReact: (NexStory, String) -> Unit,
    onSaveCloseFriends: (List<String>) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var caption by remember { mutableStateOf("") }
    var audience by remember { mutableStateOf("contacts") }
    var audienceMenu by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateListOf<String>() }
    val closeFriendIds = remember { mutableStateListOf<String>() }
    var selectedStory by remember { mutableStateOf<NexStory?>(null) }
    var signedUrl by remember(selectedStory?.id) { mutableStateOf<String?>(null) }
    var viewerNotice by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { pickedUri = uri; runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
    }
    LaunchedEffect(audience, accessToken, currentUserId) {
        if (audience == "close_friends" && accessToken.isNotBlank()) {
            val result = withContext(Dispatchers.IO) { SupabaseChat.listStoryCloseFriends(accessToken, currentUserId) }
            if (result.success) { closeFriendIds.clear(); closeFriendIds.addAll(result.value.orEmpty()) }
        }
    }
    LaunchedEffect(selectedStory?.id, accessToken) {
        val story = selectedStory ?: return@LaunchedEffect
        val link = withContext(Dispatchers.IO) { SupabaseChat.createStorySignedUrl(accessToken, story.mediaPath) }
        signedUrl = link.value
        if (story.ownerId != currentUserId) {
            val viewed = withContext(Dispatchers.IO) { SupabaseChat.markStoryViewed(accessToken, story.id, currentUserId) }
            if (!viewed.success) viewerNotice = viewed.message
        }
    }
    val audienceNames = mapOf(
        "everyone" to "Все пользователи",
        "contacts" to "Мои контакты",
        "close_friends" to "Близкие друзья",
        "selected" to "Только выбранные",
        "contacts_except" to "Контакты, кроме выбранных"
    )
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
            Text("Истории", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onRefresh) { Text("Обновить", color = Cyan) }
        }
        Text("Фото и видео доступны 24 часа. Доступ проверяется сервером.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        Button(onClick = { picker.launch(arrayOf("image/*", "video/*")) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text(if (pickedUri == null) "Выбрать фото или видео" else "Выбрать другой файл")
        }
        if (pickedUri != null) {
            Text("Файл выбран", color = Green, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp))
            OutlinedTextField(caption, { caption = it.take(500) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), label = { Text("Подпись (до 500 символов)") }, singleLine = true)
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                OutlinedButton(onClick = { audienceMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Кто увидит: ${audienceNames[audience]}") }
                DropdownMenu(expanded = audienceMenu, onDismissRequest = { audienceMenu = false }) {
                    audienceNames.forEach { (key, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { audience = key; audienceMenu = false; selectedIds.clear() }) }
                }
            }
            if (audience == "selected" || audience == "contacts_except") {
                Text("Выбери пользователей:", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
                LazyColumn(Modifier.heightIn(max = 160.dp)) {
                    items(contacts, key = { it.peerUserId.orEmpty() }) { contact ->
                        val id = contact.peerUserId.orEmpty()
                        Row(Modifier.fillMaxWidth().clickable { if (id in selectedIds) selectedIds.remove(id) else if (id.isNotBlank()) selectedIds.add(id) }.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = id in selectedIds, onCheckedChange = { checked -> if (checked && id !in selectedIds) selectedIds.add(id) else selectedIds.remove(id) })
                            Text(contact.title, color = Color.White)
                        }
                    }
                }
            }
            if (audience == "close_friends") {
                Text("Близкие друзья — отдельный список:", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
                LazyColumn(Modifier.heightIn(max = 160.dp)) {
                    items(contacts, key = { it.peerUserId.orEmpty() }) { contact ->
                        val id = contact.peerUserId.orEmpty()
                        Row(Modifier.fillMaxWidth().clickable { if (id in closeFriendIds) closeFriendIds.remove(id) else if (id.isNotBlank()) closeFriendIds.add(id) }.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = id in closeFriendIds, onCheckedChange = { checked -> if (checked && id !in closeFriendIds) closeFriendIds.add(id) else closeFriendIds.remove(id) })
                            Text(contact.title, color = Color.White)
                        }
                    }
                }
                OutlinedButton(onClick = { onSaveCloseFriends(closeFriendIds.toList()) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Text("Сохранить близких друзей")
                }
            }

            Button(onClick = { pickedUri?.let { onPublish(it, audience, selectedIds.toList(), caption) }; pickedUri = null; caption = ""; selectedIds.clear() }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), enabled = audience !in listOf("selected", "contacts_except") || selectedIds.isNotEmpty()) {
                Text("Опубликовать историю")
            }
        }
        if (notice.isNotBlank()) Text(notice, color = Color(0xFFFFC477), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        if (stories.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("Пока нет историй", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("Опубликуй фото или видео — оно будет доступно 24 часа.", color = Muted, fontSize = 12.sp)
            }
        } else {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 20.dp)) {
                items(stories, key = { it.id }) { story ->
                    Row(Modifier.fillMaxWidth().clickable { selectedStory = story; viewerNotice = "" }.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(if (story.ownerId == currentUserId) "Вы" else story.ownerId.take(1), 46)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(if (story.ownerId == currentUserId) "Ваша история" else "История пользователя", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(if (story.caption.isBlank()) "Фото или видео · 24 часа" else story.caption, color = Muted, fontSize = 12.sp, maxLines = 1)
                        }
                        Text(if (story.ownerId == currentUserId) "Моя" else "Открыть", color = Cyan, fontSize = 12.sp)
                    }
                    HorizontalDivider(color = Color(0xFF1B2638))
                }
            }
        }
    }
    if (selectedStory != null) {
        val story = selectedStory!!
        androidx.compose.ui.window.Dialog(onDismissRequest = { selectedStory = null }) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Panel).padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (story.ownerId == currentUserId) "Ваша история" else "История", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { selectedStory = null }) { Icon(Icons.Default.ArrowBack, "Закрыть", tint = Color.White) }
                }
                if (signedUrl == null) {
                    Text("Загружаю…", color = Muted, modifier = Modifier.padding(24.dp))
                } else if (story.mediaMime.startsWith("video/")) {
                    AndroidView(factory = { ctx ->
                        android.widget.VideoView(ctx).apply {
                            setVideoURI(Uri.parse(signedUrl))
                            setOnPreparedListener { it.isLooping = true; start() }
                        }
                    }, modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp))
                } else {
                    AsyncImage(model = signedUrl, contentDescription = "История", modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).clip(RoundedCornerShape(12.dp)))
                }
                if (story.caption.isNotBlank()) Text(story.caption, color = Color.White, modifier = Modifier.padding(vertical = 10.dp))
                if (viewerNotice.isNotBlank()) Text(viewerNotice, color = Muted, fontSize = 11.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf("❤️", "🔥", "😂", "👍").forEach { emoji ->
                        TextButton(onClick = { onReact(story, emoji) }, enabled = story.ownerId != currentUserId) { Text(emoji) }
                    }
                    if (story.ownerId == currentUserId) TextButton(onClick = { onDelete(story); selectedStory = null }) { Text("Удалить", color = Color(0xFFFF7895)) }
                }
            }
        }
    }
}

@Composable
private fun LoginScreen(
    email: String, onEmail: (String) -> Unit,
    password: String, onPassword: (String) -> Unit,
    isRegister: Boolean, onMode: (Boolean) -> Unit,
    busy: Boolean, notice: String,
    onForgotPassword: () -> Unit,
    onSubmit: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(86.dp).clip(RoundedCornerShape(28.dp)).background(Brush.linearGradient(listOf(Accent, Cyan))), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.ChatBubble, null, tint = Color.White, modifier = Modifier.size(42.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text("NEXCHAT", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
        Text("ТВОИ ЛЮДИ. ТВОЁ ОБЩЕНИЕ.", color = Muted, fontSize = 10.sp, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(42.dp))
        Text(if (isRegister) "Создать аккаунт" else "С возвращением", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text("Бесплатный вход по электронной почте", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 9.dp, bottom = 22.dp))
        OutlinedTextField(email, onEmail, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Электронная почта", color = Muted) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), singleLine = true, enabled = !busy)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(password, onPassword, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Пароль", color = Muted) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation())
        if (notice.isNotBlank()) Text(notice, color = Color(0xFFFFC477), fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        Spacer(Modifier.height(22.dp))
        GradientButton(if (busy) "Подожди…" else if (isRegister) "Открыть регистрацию с CAPTCHA" else "Войти", !busy, onSubmit)
        if (!isRegister) {
            TextButton(onClick = onForgotPassword, enabled = !busy) {
                Text("Забыли пароль?", color = Cyan)
            }
        }
        TextButton(onClick = { onMode(!isRegister) }, enabled = !busy) {
            Text(if (isRegister) "Уже есть аккаунт? Войти" else "Нет аккаунта? Зарегистрироваться", color = Cyan)
        }
        Text("При регистрации подтверди адрес по письму от Supabase.", color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun HomeScreen(
    chats: List<NexChat>, onNewChat: () -> Unit, onNewGroup: () -> Unit,
    onOpenChat: (NexChat) -> Unit, onProfile: () -> Unit, onCalls: () -> Unit,
    onCommunities: () -> Unit, onStories: () -> Unit,
    onSetChatOrganization: (NexChat, Boolean, String?) -> Unit,
    onSetChatNotifications: (NexChat, Boolean) -> Unit
) {
    var selectedFilter by remember { mutableStateOf("all") }
    var folderDialogChat by remember { mutableStateOf<NexChat?>(null) }
    var folderDraft by remember { mutableStateOf("") }
    val folderNames = chats.mapNotNull { it.folderName }.distinct().sorted()
    val shownChats = chats.filter { chat ->
        when {
            selectedFilter == "all" -> !chat.isArchived
            selectedFilter == "archive" -> chat.isArchived
            selectedFilter == "personal" -> !chat.isArchived && !chat.isGroup
            selectedFilter == "groups" -> !chat.isArchived && chat.isGroup
            selectedFilter.startsWith("folder:") -> !chat.isArchived && chat.folderName == selectedFilter.removePrefix("folder:")
            else -> !chat.isArchived
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).liquidGlass(RoundedCornerShape(22.dp)).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("NEXCHAT", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                Text("ОБЩЕНИЕ БЕЗ ЛИШНЕГО СБОРА ДАННЫХ", color = Muted, fontSize = 9.sp)
            }
            IconButton(onClick = onProfile) { Icon(Icons.Default.Settings, "Профиль", tint = Color.White) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Сообщения", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = onNewChat) { Icon(Icons.Default.Add, "Новый чат", tint = Cyan) }
        }
        TextButton(onClick = onNewGroup, modifier = Modifier.padding(start = 14.dp)) { Text("＋ Создать группу", color = Cyan) }
        TextButton(onClick = onCommunities, modifier = Modifier.padding(start = 14.dp)) { Text("◈ Сообщества и каналы", color = Cyan) }
        TextButton(onClick = onStories, modifier = Modifier.padding(start = 14.dp)) { Text("◉ Истории", color = Cyan) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("all" to "Все", "personal" to "Личные", "groups" to "Группы", "archive" to "Архив").forEach { (key, label) ->
                FilterChip(selected = selectedFilter == key, onClick = { selectedFilter = key }, label = { Text(label) })
            }
            folderNames.forEach { folder ->
                FilterChip(selected = selectedFilter == "folder:$folder", onClick = { selectedFilter = "folder:$folder" }, label = { Text(folder) })
            }
        }
        if (chats.isEmpty()) {
            Column(Modifier.fillMaxWidth().weight(1f).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Default.ChatBubble, null, tint = Accent, modifier = Modifier.size(48.dp))
                Text("Пока нет переписок", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
                Text("Нажми + и найди пользователя по имени.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(18.dp))
                GradientButton("Найти пользователя", true, onNewChat)
            }
        } else {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                items(shownChats, key = { it.id }) { chat ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp).liquidGlass(RoundedCornerShape(18.dp)).clickable { onOpenChat(chat) }.padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!chat.avatarUrl.isNullOrBlank()) AsyncImage(model = chat.avatarUrl, contentDescription = "Фото ${chat.title}", modifier = Modifier.size(52.dp).clip(CircleShape)) else Avatar(chat.title, 52)
                        Column(Modifier.weight(1f).padding(start = 13.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(chat.title, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                val timeLabel = chatTimeLabel(chat.updatedAt)
                                if (timeLabel.isNotBlank()) Text(timeLabel, color = Muted, fontSize = 10.sp)
                            }
                            Text(listOf(if (chat.isGroup) "Групповой чат" else if (chat.isOnline) "● В сети" else "○ Не в сети", chat.folderName).filterNotNull().joinToString(" · "), color = if (chat.isOnline && !chat.isGroup) Green else Muted, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { onSetChatOrganization(chat, !chat.isArchived, chat.folderName) }) {
                                    Text(if (chat.isArchived) "Вернуть" else "В архив", color = Cyan, fontSize = 11.sp)
                                }
                                TextButton(onClick = { folderDialogChat = chat; folderDraft = chat.folderName.orEmpty() }) {
                                    Text("Папка", color = Cyan, fontSize = 11.sp)
                                }
                                TextButton(onClick = { onSetChatNotifications(chat, !chat.notificationsEnabled) }) {
                                    Text(if (chat.notificationsEnabled) "Без звука" else "Со звуком", color = if (chat.notificationsEnabled) Cyan else Color(0xFFFFC477), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = Color(0xFF1B2638))
                }
            }
        }
        if (folderDialogChat != null) {
            AlertDialog(
                onDismissRequest = { folderDialogChat = null },
                title = { Text("Папка чата") },
                text = { OutlinedTextField(value = folderDraft, onValueChange = { folderDraft = it.take(32) }, label = { Text("Название (пусто — без папки)") }, singleLine = true) },
                confirmButton = {
                    TextButton(onClick = {
                        folderDialogChat?.let { onSetChatOrganization(it, it.isArchived, folderDraft.trim().takeIf(String::isNotEmpty)) }
                        folderDialogChat = null
                    }) { Text("Сохранить") }
                },
                dismissButton = { TextButton(onClick = { folderDialogChat = null }) { Text("Отмена") } }
            )
        }
        NavigationBar(containerColor = Panel) {
            NavigationBarItem(selected = true, onClick = {}, icon = { Icon(Icons.Default.ChatBubble, null) }, label = { Text("Чаты") })
            NavigationBarItem(selected = false, onClick = onCalls, icon = { Icon(Icons.Default.Call, null) }, label = { Text("Звонки") })
            NavigationBarItem(selected = false, onClick = onCommunities, icon = { Icon(Icons.Default.ChatBubble, null) }, label = { Text("Сообщества") })
            NavigationBarItem(selected = false, onClick = onProfile, icon = { Icon(Icons.Default.Person, null) }, label = { Text("Профиль") })
        }
    }
}

@Composable
private fun ProfileScreen(
    email: String,
    badgeLabel: String?,
    badgePlatform: String?,
    isAdmin: Boolean,
    onAdmin: () -> Unit,
    username: String,
    onUsername: (String) -> Unit,
    displayName: String,
    onDisplayName: (String) -> Unit,
    avatarUrl: String?,
    onPhotoSelected: (Uri) -> Unit,
    notice: String,
    busy: Boolean,
    onSave: () -> Unit,
    onSignOutOtherSessions: () -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit
) {
    val photoPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) onPhotoSelected(uri) }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
            Text("Профиль", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        }

        Text("Настрой имя, ник и фотографию профиля.", color = Muted, fontSize = 12.sp)
        if (!badgeLabel.isNullOrBlank()) {
            Row(Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(16.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                VerifiedBadge()
                Column {
                    Text(badgeLabel, color = Color(0xFF8EBEFF), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    if (!badgePlatform.isNullOrBlank()) Text(badgePlatform, color = Muted, fontSize = 11.sp)
                }
            }
        }
        if (isAdmin) OutlinedButton(onClick = onAdmin, modifier = Modifier.fillMaxWidth()) { Text("Открыть админ-панель") }
        if (!avatarUrl.isNullOrBlank()) {
            AsyncImage(model = avatarUrl, contentDescription = "Фото профиля", modifier = Modifier.size(104.dp).clip(CircleShape))
        } else {
            Avatar(displayName.ifBlank { username }, 104)
        }
        OutlinedButton(onClick = { photoPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фотографию") }
        Text("JPG, PNG или WebP · до 5 МБ", color = Muted, fontSize = 11.sp)
        InfoCard("Электронная почта", email)
        OutlinedTextField(
            value = displayName, onValueChange = { onDisplayName(it.take(80)) },
            modifier = Modifier.fillMaxWidth(), label = { Text("Отображаемое имя") },
            supportingText = { Text("${displayName.length}/80 символов") },
            singleLine = true, enabled = !busy
        )
        OutlinedTextField(
            value = username, onValueChange = { value ->
                onUsername(value.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(32))
            },
            modifier = Modifier.fillMaxWidth(), label = { Text("Уникальный ник") },
            leadingIcon = { Text("@", color = Cyan) },
            supportingText = { Text("3–32 символа: латинские буквы, цифры и _") },
            singleLine = true, enabled = !busy
        )
        if (notice.isNotBlank()) {
            Text(notice, color = if (notice == "Профиль сохранён.") Green else Color(0xFFFFC477), fontSize = 12.sp)
        }
        val profileValid = username.matches(Regex("^[A-Za-z0-9_]{3,32}$")) &&
            displayName.isNotBlank() && displayName.length <= 80
        GradientButton(
            if (busy) "Подожди…" else "Сохранить профиль",
            !busy && profileValid,
            onSave
        )
        if (!profileValid && !busy) {
            Text("Для сохранения укажи ник длиной 3–32 символа и отображаемое имя.", color = Muted, fontSize = 11.sp)
        }
        TextButton(onClick = onSignOutOtherSessions, enabled = !busy) {
            Text("Завершить сеансы на других устройствах", color = Cyan)
        }
        TextButton(onClick = onLogout, enabled = !busy) {
            Text("Выйти из аккаунта", color = Color(0xFFFF9A9A))
        }
    }
}

@Composable
private fun UserSearchScreen(
    query: String, onQuery: (String) -> Unit,
    users: List<NexSearchUser>, message: String, busy: Boolean,
    onSearch: () -> Unit, onSelect: (String) -> Unit, onBack: () -> Unit
) {
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
            Text("Новая переписка", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
        Text("Найди человека по имени или @нику NEXCHAT.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 14.dp))
        OutlinedTextField(
            value = query, onValueChange = onQuery, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Имя пользователя или ник") },
            leadingIcon = { Icon(Icons.Default.Search, null, tint = Muted) },
            singleLine = true
        )
        Spacer(Modifier.height(10.dp))
        GradientButton(if (busy) "Подожди…" else "Найти", !busy, onSearch)
        if (message.isNotBlank()) Text(message, color = Color(0xFFFFC477), fontSize = 12.sp, modifier = Modifier.padding(12.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(users, key = { it.username }) { user ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).liquidGlass(RoundedCornerShape(16.dp)).clickable(enabled = !busy) { onSelect(user.username) }.padding(vertical = 11.dp, horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!user.avatarUrl.isNullOrBlank()) AsyncImage(model = user.avatarUrl, contentDescription = "Фото ${user.displayName}", modifier = Modifier.size(44.dp).clip(CircleShape)) else Avatar(user.displayName, 44)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(user.displayName, color = Color.White, fontWeight = FontWeight.SemiBold)
                            if (!user.badgeLabel.isNullOrBlank()) VerifiedBadge()
                        }
                        if (!user.badgeLabel.isNullOrBlank()) Text(user.badgeLabel, color = Color(0xFF8EBEFF), fontSize = 10.sp)
                        Text("@${user.username}", color = Cyan, fontSize = 12.sp)
                        Text(if (user.isOnline) "● В сети" else "○ Не в сети", color = if (user.isOnline) Green else Muted, fontSize = 10.sp)
                    }
                    Text("Написать", color = Cyan, fontSize = 12.sp)
                }
                HorizontalDivider(color = Color(0xFF1B2638))
            }
        }
    }
}

@Composable
private fun GroupCreateScreen(
    title: String, onTitle: (String) -> Unit,
    usernames: String, onUsernames: (String) -> Unit,
    notice: String, busy: Boolean, onCreate: () -> Unit, onBack: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
            Text("Новая группа", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Text("Создай группу и пригласи людей по их никам NEXCHAT.", color = Muted, fontSize = 12.sp)
        OutlinedTextField(
            value = title, onValueChange = onTitle, modifier = Modifier.fillMaxWidth(),
            label = { Text("Название группы") }, singleLine = true, enabled = !busy
        )
        OutlinedTextField(
            value = usernames, onValueChange = onUsernames, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            label = { Text("Ники участников") },
            placeholder = { Text("@alex, @maria, @dan") },
            supportingText = { Text("Можно перечислить через запятую или с новой строки. Себя добавлять не нужно.") },
            enabled = !busy
        )
        if (notice.isNotBlank()) Text(notice, color = Color(0xFFFFC477), fontSize = 12.sp)
        GradientButton(if (busy) "Создаём…" else "Создать группу", !busy, onCreate)
        Text("Ты автоматически станешь администратором группы.", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun GroupManageScreen(
    group: NexChat, members: List<NexGroupMember>,
    inviteUsername: String, onInviteUsername: (String) -> Unit,
    notice: String, busy: Boolean, currentUserId: String,
    onInvite: () -> Unit, onRemove: (NexGroupMember) -> Unit,
    onDeleteGroup: () -> Unit, onBack: () -> Unit
) {
    var confirmDelete by remember { mutableStateOf(false) }
    val currentIsAdmin = members.any { it.userId == currentUserId && it.isAdmin }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text("Управление группой", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text(group.title, color = Muted, fontSize = 12.sp)
            }
        }
        if (currentIsAdmin) {
            Text("Добавить участника", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
            OutlinedTextField(
                value = inviteUsername, onValueChange = onInviteUsername,
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("@username") }, enabled = !busy
            )
            Spacer(Modifier.height(8.dp))
            GradientButton(if (busy) "Подожди…" else "Пригласить", !busy, onInvite)
        } else {
            Text("Список участников. Управлять составом может администратор.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 12.dp))
        }
        if (notice.isNotBlank()) Text(notice, color = Color(0xFFFFC477), fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
        if (currentIsAdmin) {
            OutlinedButton(
                onClick = { confirmDelete = true }, enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF8585))
            ) { Text("Удалить группу") }
        }
        Text("Участники · ${members.size}", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(members, key = { it.userId }) { member ->
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(member.displayName.ifBlank { member.username }, 42)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(member.displayName.ifBlank { member.username }, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("@${member.username} · ${if (member.isAdmin) "Администратор" else "Участник"}", color = if (member.isAdmin) Cyan else Muted, fontSize = 11.sp)
                    }
                    if (currentIsAdmin && !member.isAdmin && !busy) {
                        TextButton(onClick = { onRemove(member) }) { Text("Убрать", color = Color(0xFFFF9A9A)) }
                    }
                }
                HorizontalDivider(color = Color(0xFF1B2638))
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { if (!busy) confirmDelete = false },
            title = { Text("Удалить группу?") },
            text = { Text("Группа, сообщения и история звонков будут удалены для всех участников. Это действие нельзя отменить.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDeleteGroup() }, enabled = !busy) {
                    Text("Удалить", color = Color(0xFFFF8585))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }, enabled = !busy) { Text("Отмена") }
            }
        )
    }
}

@Composable
private fun VideoMessageRecorder(
    onClose: () -> Unit,
    onRecorded: (Uri) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var frontCamera by remember { mutableStateOf(true) }
    var cameraError by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var recordingObject by remember { mutableStateOf<androidx.camera.video.Recording?>(null) }
    var videoCapture by remember { mutableStateOf<androidx.camera.video.VideoCapture<androidx.camera.video.Recorder>?>(null) }
    var cameraControl by remember { mutableStateOf<androidx.camera.core.CameraControl?>(null) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var maxZoomRatio by remember { mutableFloatStateOf(1f) }
    val previewView = remember {
        androidx.camera.view.PreviewView(context).apply {
            scaleType = androidx.camera.view.PreviewView.ScaleType.FILL_CENTER
            implementationMode = androidx.camera.view.PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val provider by produceState<androidx.camera.lifecycle.ProcessCameraProvider?>(initialValue = null) {
        val future = androidx.camera.lifecycle.ProcessCameraProvider.getInstance(context)
        future.addListener({ value = runCatching { future.get() }.getOrNull() },
            androidx.core.content.ContextCompat.getMainExecutor(context))
    }
    LaunchedEffect(provider, frontCamera) {
        val cameraProvider = provider ?: return@LaunchedEffect
        runCatching {
            cameraProvider.unbindAll()
            val preview = androidx.camera.core.Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            val recorder = androidx.camera.video.Recorder.Builder()
                .setQualitySelector(androidx.camera.video.QualitySelector.from(androidx.camera.video.Quality.SD))
                .build()
            val capture = androidx.camera.video.VideoCapture.withOutput(recorder)
            val selector = if (frontCamera) androidx.camera.core.CameraSelector.DEFAULT_FRONT_CAMERA
                else androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA
            val camera = cameraProvider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
            videoCapture = capture
            cameraControl = camera.cameraControl
            maxZoomRatio = camera.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f
            zoomRatio = 1f
            cameraError = ""
        }.onFailure {
            videoCapture = null
            cameraControl = null
            maxZoomRatio = 1f
            zoomRatio = 1f
            cameraError = "Не удалось открыть камеру: ${it.message ?: "проверь разрешения"}"
        }
    }
    fun stopRecording() {
        recordingObject?.stop()
        recordingObject = null
        recording = false
        locked = false
    }
    fun startRecording() {
        val capture = videoCapture ?: run {
            cameraError = "Камера ещё запускается. Попробуй через секунду."
            return
        }
        if (recordingObject != null) return
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "NEXCHAT_${System.currentTimeMillis()}.mp4")
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Movies/NEXCHAT")
            }
        }
        val output = androidx.camera.video.MediaStoreOutputOptions.Builder(
            context.contentResolver, android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(values).build()
        runCatching {
            recordingObject = capture.output.prepareRecording(context, output)
                .withAudioEnabled()
                .start(androidx.core.content.ContextCompat.getMainExecutor(context)) { event ->
                    if (event is androidx.camera.video.VideoRecordEvent.Finalize) {
                        recordingObject = null
                        recording = false
                        locked = false
                        if (!event.hasError()) onRecorded(event.outputResults.outputUri)
                        else cameraError = "Не удалось сохранить видео (код ${event.error})."
                    }
                }
            recording = true
            cameraError = ""
        }.onFailure {
            recordingObject = null
            recording = false
            cameraError = "Не удалось начать запись: ${it.message ?: "ошибка камеры"}"
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { recordingObject?.stop() }
            recordingObject = null
            runCatching { provider?.unbindAll() }
        }
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { if (!recording) onClose() },
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(Modifier.fillMaxSize().background(Color(0x66050A14)), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 350.dp).fillMaxWidth(0.92f)
                    .clip(RoundedCornerShape(30.dp)).background(Color(0xFF101827))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Видеосообщение", color = Color.White, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    IconButton(onClick = onClose, enabled = !recording) {
                        Icon(Icons.Default.ArrowBack, "Закрыть камеру", tint = Color.White)
                    }
                }
                Box(
                    Modifier.size(244.dp).clip(CircleShape).background(Color(0xFF101827))
                        .pointerInput(cameraControl, maxZoomRatio) {
                            var currentZoom = zoomRatio
                            awaitEachGesture {
                                var previousDistance = 0f
                                do {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        val first = pressed[0].position
                                        val second = pressed[1].position
                                        val dx = first.x - second.x
                                        val dy = first.y - second.y
                                        val distance = kotlin.math.sqrt(dx * dx + dy * dy)
                                        if (previousDistance > 0f && maxZoomRatio > 1f) {
                                            val zoomChange = distance / previousDistance
                                            currentZoom = (currentZoom * zoomChange).coerceIn(1f, maxZoomRatio)
                                            zoomRatio = currentZoom
                                            runCatching { cameraControl?.setZoomRatio(currentZoom) }
                                        }
                                        previousDistance = distance
                                        pressed.forEach { it.consume() }
                                    } else {
                                        previousDistance = 0f
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                ) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize().clip(CircleShape)
                    )
                    IconButton(
                        onClick = { if (!recording) frontCamera = !frontCamera },
                        enabled = !recording && cameraError.isEmpty(),
                        modifier = Modifier.align(Alignment.TopEnd)
                            .padding(8.dp).background(Color(0x88000000), CircleShape)
                    ) {
                        Text("↻", color = Color.White, fontSize = 25.sp)
                    }
                }

                if (recording) {
                    Text(
                        if (locked) "● ИДЁТ ЗАПИСЬ · нажми стоп"
                        else "● ИДЁТ ЗАПИСЬ · удерживай кнопку",
                        color = Color(0xFFFF7777), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                } else {
                    Text("Готово к записи", color = Color.White.copy(alpha = 0.75f),
                        fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
                }
                if (cameraError.isNotBlank()) {
                    Text(cameraError, color = Color(0xFFFFAAAA), fontSize = 11.sp,
                        modifier = Modifier.padding(top = 6.dp))
                }

                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                        if (recording && locked) {
                            IconButton(onClick = { stopRecording() }) {
                                Icon(Icons.Default.Stop, "Остановить запись", tint = Color.White,
                                    modifier = Modifier.size(36.dp))
                            }
                        }
                    }
                    Box(
                        Modifier.size(86.dp).clip(CircleShape)
                            .background(if (recording) Color(0xFFFF4E61) else Color.White)
                            .padding(6.dp)
                            .clip(CircleShape)
                            .background(if (recording) Color(0xFFFF4E61) else Color(0xFFDD4055))
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val longPress = awaitLongPressOrCancellation(down.id)
                                    if (longPress != null && !recording) {
                                        startRecording()
                                        var didLock = false
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!didLock && down.position.y - change.position.y > 85f) {
                                                didLock = true
                                                locked = true
                                            }
                                            if (!change.pressed) {
                                                if (!didLock) stopRecording()
                                                break
                                            }
                                            change.consume()
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("●", color = Color.White, fontSize = 32.sp)
                    }
                    Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                        if (recording && locked) {
                            IconButton(onClick = { stopRecording() }) {
                                Icon(Icons.Default.Stop, "Завершить", tint = Color.White,
                                    modifier = Modifier.size(36.dp))
                            }
                        }
                    }
                }
                if (recording && locked) {
                    TextButton(onClick = { stopRecording() }, modifier = Modifier.padding(top = 4.dp)) {
                        Text("Завершить и отправить", color = Color.White)
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    "Удерживай красную кнопку для записи. Проведи вверх, чтобы закрепить запись и отпустить кнопку. Разведи два пальца, чтобы приблизить изображение.",
                    color = Color.White.copy(alpha = 0.78f), fontSize = 10.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 14.sp
                )
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatScreen(
    chat: NexChat, messages: List<NexMessage>, callHistory: List<NexCallHistory>,
    currentUserId: String, accessToken: String, callNotice: String,
    draft: String, onDraft: (String) -> Unit, silentSendEnabled: Boolean, onToggleSilentSend: () -> Unit, replyingToMessage: NexMessage?, onReplyMessage: (NexMessage?) -> Unit, availableChats: List<NexChat>, sendingMessage: Boolean, onSend: () -> Unit, onBack: () -> Unit,
    onAttach: (Uri) -> Unit, onOpenAttachment: (NexMessage) -> Unit, onDeleteMessage: (NexMessage) -> Unit, onHideMessage: (NexMessage) -> Unit, onVoiceReady: (File, (String) -> Unit) -> Unit,
    onAudioCall: () -> Unit, onVideoCall: () -> Unit, loadingOlderMessages: Boolean, noOlderMessages: Boolean, onLoadOlder: () -> Unit, onManage: (() -> Unit)? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var messageSearchActive by remember(chat.id) { mutableStateOf(false) }
    var messageSearchQuery by remember(chat.id) { mutableStateOf("") }
    var messageSearchResults by remember(chat.id) { mutableStateOf(emptyList<NexMessage>()) }
    var messageSearchStatus by remember(chat.id) { mutableStateOf("") }
    var messageSearchBusy by remember(chat.id) { mutableStateOf(false) }
    var showScheduledDialog by remember(chat.id) { mutableStateOf(false) }
    var scheduledForInput by remember(chat.id) { mutableStateOf("") }
    var scheduledItems by remember(chat.id) { mutableStateOf(emptyList<NexScheduledMessage>()) }
    var scheduledNotice by remember(chat.id) { mutableStateOf("") }
    var scheduledBusy by remember(chat.id) { mutableStateOf(false) }
    var pollVotes by remember(chat.id) { mutableStateOf(emptyList<NexPollVote>()) }
    var selectedMessageIds by remember(chat.id) { mutableStateOf(emptySet<String>()) }
    var locallyHiddenMessageIds by remember(chat.id) { mutableStateOf(emptySet<String>()) }
    val displayedMessages = (if (messageSearchActive) messageSearchResults else messages).filterNot { it.id in locallyHiddenMessageIds }
    var groupRoster by remember(chat.id) { mutableStateOf(emptyList<NexGroupMember>()) }
    var typingCount by remember(chat.id) { mutableIntStateOf(0) }
    var reactionCounts by remember(chat.id) { mutableStateOf<Map<String, Map<String, Int>>>(emptyMap()) }
    val messageIdsForReactions = messages.joinToString(",") { it.id }
    LaunchedEffect(chat.id, accessToken) {
        if (chat.isGroup) {
            while (true) {
                val roster = withContext(Dispatchers.IO) { SupabaseChat.listGroupMembers(accessToken, chat.id) }
                if (roster.success) groupRoster = roster.value.orEmpty()
                delay(20_000L)
            }
        } else groupRoster = emptyList()
    }
    LaunchedEffect(chat.id, accessToken, currentUserId, draft) {
        if (draft.isNotBlank()) withContext(Dispatchers.IO) { SupabaseChat.publishTyping(accessToken, chat.id, currentUserId) }
        else withContext(Dispatchers.IO) { SupabaseChat.clearTyping(accessToken, chat.id, currentUserId) }
    }
    LaunchedEffect(chat.id, accessToken, currentUserId) {
        onReplyMessage(null)
        val saved = withContext(Dispatchers.IO) { SupabaseChat.loadChatDraft(accessToken, chat.id, currentUserId) }
        if (saved.success) onDraft(saved.value.orEmpty())
    }
    LaunchedEffect(chat.id, accessToken, currentUserId, draft) {
        delay(700L)
        withContext(Dispatchers.IO) { SupabaseChat.saveChatDraft(accessToken, chat.id, currentUserId, draft) }
    }
    LaunchedEffect(chat.id, accessToken, currentUserId) {
        while (true) {
            val status = withContext(Dispatchers.IO) { SupabaseChat.loadTypingUsers(accessToken, chat.id, currentUserId) }
            if (status.success) typingCount = status.value ?: 0
            delay(3_000L)
        }
    }
    LaunchedEffect(chat.id, accessToken, messages.joinToString("|") { it.id }) {
        while (true) {
            val pollIds = messages.filter { it.messageType == "poll" }.map { it.id }
            val result = withContext(Dispatchers.IO) { SupabaseChat.loadPollVotes(accessToken, pollIds) }
            if (result.success) pollVotes = result.value.orEmpty()
            delay(5_000L)
        }
    }
    LaunchedEffect(chat.id, accessToken, messageIdsForReactions) {
        while (true) {
            val result = withContext(Dispatchers.IO) { SupabaseChat.loadMessageReactions(accessToken, messages.map { it.id }) }
            if (result.success) reactionCounts = result.value.orEmpty()
            delay(8_000L)
        }
    }
    var peerStatusText by remember(chat.id) { mutableStateOf(if (chat.isOnline) "● В сети" else "○ Не в сети") }
    LaunchedEffect(chat.peerUserId, accessToken) {
        val peerId = chat.peerUserId ?: return@LaunchedEffect
        while (true) {
            val status = withContext(Dispatchers.IO) {
                SupabaseChat.getUserPresenceText(accessToken, peerId)
            }
            if (status.success) peerStatusText = status.value.orEmpty()
            delay(15_000L)
        }
    }
    var pendingVideoCall by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var recording by remember { mutableStateOf(false) }
    var recordNotice by remember { mutableStateOf("") }
    var voiceAmplitude by remember { mutableIntStateOf(0) }
    LaunchedEffect(recording) {
        while (recording) {
            voiceAmplitude = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0).coerceIn(0, 32767)
            delay(75)
        }
        voiceAmplitude = 0
    }
    var selectedDeleteMessageId by remember { mutableStateOf<String?>(null) }
    var showPollDialog by remember(chat.id) { mutableStateOf(false) }
    var pollQuestion by remember(chat.id) { mutableStateOf("") }
    var pollOptions by remember(chat.id) { mutableStateOf(listOf("", "")) }
    var editingMessage by remember { mutableStateOf<NexMessage?>(null) }
    var editMessageText by remember { mutableStateOf("") }
    var forwardingMessage by remember { mutableStateOf<NexMessage?>(null) }
    val messageListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val messageIdsKey = messages.joinToString("|") { it.id }
    val outgoingMessageIds = messages.filter { it.senderId == currentUserId }.map { it.id }
    val outgoingMessageIdsKey = outgoingMessageIds.joinToString("|")
    var messageReceipts by remember(chat.id) {
        mutableStateOf<Map<String, List<NexMessageReceipt>>>(emptyMap())
    }
    var markedReadMessageIds by remember(chat.id) { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(chat.id, currentUserId, messageIdsKey) {
        snapshotFlow {
            messageListState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }
        }.collect { visibleIds ->
            val pending = visibleIds.filter { id ->
                id !in markedReadMessageIds && messages.any { it.id == id && it.senderId != currentUserId }
            }
            if (pending.isNotEmpty()) {
                val marked = withContext(Dispatchers.IO) {
                    SupabaseChat.markMessagesRead(accessToken, currentUserId, pending)
                }
                if (marked.success) markedReadMessageIds = markedReadMessageIds + pending
            }
        }
    }

    LaunchedEffect(chat.id, accessToken, outgoingMessageIdsKey) {
        if (outgoingMessageIds.isEmpty()) {
            messageReceipts = emptyMap()
            return@LaunchedEffect
        }
        while (true) {
            val result = withContext(Dispatchers.IO) {
                SupabaseChat.loadMessageReceipts(accessToken, outgoingMessageIds)
            }
            if (result.success) {
                messageReceipts = result.value.orEmpty().groupBy { it.messageId }
            }
            delay(5_000L)
        }
    }
    var initialChatScrollDone by remember { mutableStateOf(false) }
    val chatIsAtBottom by remember {
        derivedStateOf {
            val info = messageListState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            info.totalItemsCount == 0 || (last != null && last.index >= info.totalItemsCount - 1 &&
                last.offset + last.size >= info.viewportEndOffset - 48)
        }
    }
    LaunchedEffect(messages.lastOrNull()?.id, messages.size, callHistory.size) {
        val lastMessageIsMine = messages.lastOrNull()?.senderId == currentUserId
        val shouldStickToBottom = !initialChatScrollDone || chatIsAtBottom || lastMessageIsMine
        val expectedItems = messages.size + callHistory.size + 1 + if (callHistory.isNotEmpty()) 1 else 0
        val itemCount = snapshotFlow {
            messageListState.layoutInfo.totalItemsCount
        }.first { it >= expectedItems }
        val lastIndex = itemCount - 1
        if (lastIndex >= 0 && shouldStickToBottom) {
            if (!initialChatScrollDone) {
                messageListState.scrollToItem(lastIndex)
                initialChatScrollDone = true
            } else {
                messageListState.animateScrollToItem(lastIndex)
            }
        } else if (!initialChatScrollDone && itemCount > 0) {
            messageListState.scrollToItem(lastIndex)
            initialChatScrollDone = true
        }
    }
    var imagePreviewUrl by remember { mutableStateOf<String?>(null) }
    var imagePreviewName by remember { mutableStateOf("") }
    fun startRequestedCall() {
        if (pendingVideoCall) onVideoCall() else onAudioCall()
    }
    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        // Bluetooth is optional: continue the call even if headset access is denied.
        startRequestedCall()
    }
    fun continueCallWithBluetoothPermission() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            bluetoothPermissionLauncher.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
        } else startRequestedCall()
    }
    val callPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.values.all { it }) {
            continueCallWithBluetoothPermission()
        } else {
            recordNotice = "Для звонка нужно разрешить доступ к микрофону${if (pendingVideoCall) " и камере" else ""}."
        }
    }
    fun requestCall(video: Boolean) {
        pendingVideoCall = video
        val required = if (video) arrayOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA)
            else arrayOf(android.Manifest.permission.RECORD_AUDIO)
        if (required.all { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) {
            continueCallWithBluetoothPermission()
        } else callPermissionLauncher.launch(required)
    }
    val microphonePermission = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val file = File(context.cacheDir, "voice_" + System.currentTimeMillis() + ".m4a")
            runCatching {
                val newRecorder = MediaRecorder().apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    // Smaller mono AAC files upload faster while keeping speech clear.
                    setAudioEncodingBitRate(48000)
                    setAudioSamplingRate(24000)
                    setOutputFile(file.absolutePath)
                    prepare()
                    start()
                }
                recorder = newRecorder
                recordingFile = file
                recording = true
                recordNotice = "Идёт запись… Нажми Стоп для отправки."
            }.onFailure {
                recorder?.release()
                recorder = null
                recording = false
                recordNotice = "Не удалось начать запись."
            }
        } else recordNotice = "Разреши доступ к микрофону, чтобы записать голосовое сообщение."
    }
    DisposableEffect(Unit) {
        onDispose {
            val activeRecorder = recorder
            if (activeRecorder != null) {
                runCatching { activeRecorder.stop() }
                activeRecorder.release()
                recordingFile?.delete()
            }
        }
    }
    val attachmentPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) onAttach(uri) }
    var showVideoRecorder by remember { mutableStateOf(false) }
    val videoMessagePermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions[android.Manifest.permission.CAMERA] == true &&
            permissions[android.Manifest.permission.RECORD_AUDIO] == true
        ) showVideoRecorder = true
        else recordNotice = "Разреши доступ к камере и микрофону для видеосообщений."
    }
    fun requestVideoMessage() {
        val required = arrayOf(android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO)
        if (required.all { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) {
            showVideoRecorder = true
        } else videoMessagePermission.launch(required)
    }
    fun finishVoiceAndSend() {
        val finished = recordingFile
        val stopped = runCatching { recorder?.stop() }.isSuccess
        runCatching { recorder?.release() }
        recorder = null
        recording = false
        recordingFile = null
        if (stopped && finished != null && finished.exists() && finished.length() > 1024L) {
            recordNotice = "Отправляю голосовое сообщение…"
            onVoiceReady(finished) { result -> recordNotice = result }
        } else {
            finished?.delete()
            recordNotice = "Не удалось завершить запись. Попробуй ещё раз."
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, enabled = !recording) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
            Avatar(chat.title, 42)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(chat.title, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(
                    if (chat.isGroup) "Групповой чат" else peerStatusText,
                    color = if (chat.isGroup || peerStatusText.startsWith("●")) Green else Muted,
                    fontSize = 10.sp
                )
            }
            IconButton(onClick = {
                messageSearchActive = !messageSearchActive
                messageSearchQuery = ""
                messageSearchResults = emptyList()
                messageSearchStatus = ""
            }, enabled = !recording) {
                Icon(Icons.Default.Search, if (messageSearchActive) "Закрыть поиск" else "Поиск по сообщениям", tint = Cyan)
            }
            // Audio/video calling is available in both direct and group chats.
            IconButton(onClick = { requestCall(false) }, enabled = !recording) {
                Icon(Icons.Default.Call, if (chat.isGroup) "Групповой аудиозвонок" else "Аудиозвонок", tint = Cyan)
            }
            IconButton(onClick = { requestCall(true) }, enabled = !recording) {
                Icon(Icons.Default.Videocam, if (chat.isGroup) "Групповой видеозвонок" else "Видеозвонок", tint = Cyan)
            }
            if (onManage != null) IconButton(onClick = onManage) { Icon(Icons.Default.Settings, "Управление группой", tint = Cyan) }
        }
        HorizontalDivider(color = Color(0xFF1B2638))
        if (selectedMessageIds.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(selectedMessageIds.size.toString() + " выбрано", color = Cyan, modifier = Modifier.weight(1f))
                TextButton(onClick = { selectedMessageIds = emptySet() }) { Text("Отмена", color = Muted) }
                TextButton(onClick = {
                    val ids = selectedMessageIds.toList()
                    scope.launch {
                        val hidden = withContext(Dispatchers.IO) {
                            SupabaseChat.hideMessagesForMe(accessToken, currentUserId, ids)
                        }
                        if (hidden.success) {
                            locallyHiddenMessageIds = locallyHiddenMessageIds + ids
                            selectedMessageIds = emptySet()
                            selectedDeleteMessageId = null
                            recordNotice = "Сообщения скрыты только у тебя."
                        } else recordNotice = hidden.message
                    }
                }) { Text("Скрыть у меня", color = Color(0xFFFF9292)) }
            }
        }
        if (messageSearchActive) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = messageSearchQuery,
                    onValueChange = { messageSearchQuery = it.take(120) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("Поиск по сообщениям") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = Cyan, unfocusedBorderColor = Muted,
                        focusedLabelColor = Cyan, unfocusedLabelColor = Muted,
                        cursorColor = Cyan
                    )
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    enabled = !messageSearchBusy && messageSearchQuery.trim().length >= 2,
                    onClick = {
                        scope.launch {
                            messageSearchBusy = true
                            messageSearchStatus = "Ищем…"
                            val result = withContext(Dispatchers.IO) {
                                SupabaseChat.searchMessages(accessToken, chat.id, messageSearchQuery)
                            }
                            if (result.success) {
                                messageSearchResults = result.value.orEmpty()
                                messageSearchStatus = "Найдено: ${messageSearchResults.size}"
                            } else {
                                messageSearchStatus = result.message
                            }
                            messageSearchBusy = false
                        }
                    }
                ) {
                    if (messageSearchBusy) CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                    else Icon(Icons.Default.Search, "Найти", tint = Cyan)
                }
            }
            if (messageSearchStatus.isNotBlank()) {
                Text(messageSearchStatus, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp))
            }
        }
        if (chat.isGroup && groupRoster.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp)) {
                Text("Участники · ${groupRoster.size}", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(groupRoster.joinToString(" · ") { it.displayName.ifBlank { it.username } }, color = Muted, fontSize = 10.sp, maxLines = 2)
            }
            HorizontalDivider(color = Color(0xFF1B2638))
        }
        if (typingCount > 0) Text(if (typingCount == 1) "Собеседник печатает…" else "Участники печатают…", color = Cyan, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp))
        if (callNotice.isNotBlank()) {
            Text(
                callNotice,
                color = Color(0xFFFFD18A),
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color(0xFF302719)).padding(10.dp)
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(
            state = messageListState,
            modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            if (callHistory.isNotEmpty()) {
                item { Text("История звонков", color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                items(callHistory, key = { "call-" + it.callId }) { call -> CallHistoryRow(call, currentUserId) }
            }
            item(key = "load-older-messages") {
                TextButton(
                    onClick = onLoadOlder,
                    enabled = !loadingOlderMessages && !noOlderMessages,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        when {
                            loadingOlderMessages -> "Загружаем сообщения…"
                            noOlderMessages -> "Это начало переписки"
                            else -> "Загрузить предыдущие сообщения"
                        },
                        color = if (noOlderMessages) Muted else Cyan,
                        fontSize = 12.sp
                    )
                }
            }
            if (messageSearchActive && messageSearchResults.isEmpty() && messageSearchStatus.startsWith("Найдено: 0")) {
                item { Text("Ничего не найдено.", color = Muted, modifier = Modifier.fillMaxWidth().padding(24.dp)) }
            }
            items(displayedMessages, key = { it.id }) { message ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = if (message.senderId == currentUserId) Alignment.End else Alignment.Start
                ) {
                Row(
                    Modifier.fillMaxWidth().combinedClickable(
                        onClick = {
                            if (selectedMessageIds.isNotEmpty()) {
                                selectedMessageIds = if (message.id in selectedMessageIds) selectedMessageIds - message.id else selectedMessageIds + message.id
                            } else if (selectedDeleteMessageId == message.id) selectedDeleteMessageId = null
                        },
                        onLongClick = {
                            selectedDeleteMessageId = null
                            selectedMessageIds = if (message.id in selectedMessageIds) selectedMessageIds - message.id else selectedMessageIds + message.id
                        }
                    ).then(if (message.id in selectedMessageIds) Modifier.background(Color(0x334D9FFF), RoundedCornerShape(14.dp)) else Modifier),
                    horizontalArrangement = if (message.senderId == currentUserId) Arrangement.End else Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isAudioAttachment(message) && !message.attachmentPath.isNullOrBlank()) {
                        AudioMessageBubble(message, accessToken)
                    } else if (message.messageType == "video" && !message.attachmentPath.isNullOrBlank()) {
                        CircularVideoMessage(message = message, accessToken = accessToken)
                    } else if (message.messageType == "image" && !message.attachmentPath.isNullOrBlank()) {
                        val previewUrl by produceState<String?>(initialValue = null, message.attachmentPath, accessToken) {
                            value = withContext(Dispatchers.IO) {
                                SupabaseChat.createChatMediaSignedUrl(accessToken, message.attachmentPath!!).value
                            }
                        }
                        Column(
                            Modifier.widthIn(max = 260.dp).clip(RoundedCornerShape(16.dp))
                                .then(if (message.senderId == currentUserId) Modifier.background(Color(0xCC31558C)) else Modifier.liquidGlass(RoundedCornerShape(16.dp)))
                                .clickable { if (!previewUrl.isNullOrBlank()) { imagePreviewUrl = previewUrl; imagePreviewName = message.attachmentName ?: "Изображение" } }.padding(8.dp)
                        ) {
                            if (previewUrl != null) {
                                AsyncImage(model = previewUrl, contentDescription = message.attachmentName ?: "Изображение",
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(12.dp)))
                            } else {
                                Text("Загружаю изображение…", color = Muted, modifier = Modifier.padding(12.dp))
                            }
                            Text(message.attachmentName ?: "Изображение", color = Color.White, fontSize = 11.sp,
                                modifier = Modifier.padding(top = 6.dp))
                        }
                    } else if (!message.attachmentPath.isNullOrBlank()) {
                        FileAttachmentBubble(message = message, outgoing = message.senderId == currentUserId) {
                            onOpenAttachment(message)
                        }
                    } else if (message.messageType == "poll") {
                        PollMessageBubble(
                            message = message,
                            votes = pollVotes.filter { it.pollMessageId == message.id },
                            currentUserId = currentUserId,
                            onVote = { optionIndex ->
                                scope.launch {
                                    val voted = withContext(Dispatchers.IO) {
                                        SupabaseChat.castPollVote(accessToken, message.id, currentUserId, optionIndex)
                                    }
                                    if (voted.success) {
                                        val refreshed = withContext(Dispatchers.IO) {
                                            SupabaseChat.loadPollVotes(accessToken, messages.filter { it.messageType == "poll" }.map { it.id })
                                        }
                                        if (refreshed.success) pollVotes = refreshed.value.orEmpty()
                                    } else recordNotice = voted.message
                                }
                            }
                        )
                    } else {
                        Text(
                            message.body,
                            color = Color.White, fontSize = 14.sp,
                            modifier = Modifier.widthIn(max = 290.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .then(if (message.senderId == currentUserId) Modifier.background(Brush.horizontalGradient(listOf(Accent.copy(alpha = .9f), Color(0xFF344A8A).copy(alpha = .9f)))) else Modifier.liquidGlass(RoundedCornerShape(18.dp)))
                                .padding(13.dp)
                        )
                    }
                    if (selectedDeleteMessageId == message.id) {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onReplyMessage(message); selectedDeleteMessageId = null }, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp)) { Text("Ответить", color = Cyan, fontSize = 10.sp) }
                            TextButton(onClick = { selectedDeleteMessageId = null; forwardingMessage = message }, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp)) { Text("Переслать", color = Cyan, fontSize = 10.sp) }
                            TextButton(onClick = {
                                selectedDeleteMessageId = null
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) { SupabaseChat.saveMessage(accessToken, message.id, currentUserId) }
                                    recordNotice = if (saved.success) "Сообщение сохранено." else saved.message
                                }
                            }, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp)) { Text("Сохранить", color = Cyan, fontSize = 10.sp) }
                            TextButton(onClick = {
                                selectedDeleteMessageId = null
                                scope.launch {
                                    val pinned = withContext(Dispatchers.IO) { SupabaseChat.pinMessage(accessToken, chat.id, message.id, currentUserId) }
                                    recordNotice = if (pinned.success) "Сообщение закреплено." else pinned.message
                                }
                            }, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp)) { Text("Закрепить", color = Cyan, fontSize = 10.sp) }
                            TextButton(onClick = { selectedDeleteMessageId = null; onHideMessage(message) }, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp)) { Text("Скрыть у себя", color = Muted, fontSize = 10.sp) }
                            if (message.senderId == currentUserId) {
                                TextButton(onClick = { selectedDeleteMessageId = null; editingMessage = message; editMessageText = message.body }, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp)) { Text("Изменить", color = Cyan, fontSize = 10.sp) }
                                TextButton(onClick = { selectedDeleteMessageId = null; onDeleteMessage(message) }, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp)) { Text("Удалить у всех", color = Color(0xFFFF9292), fontSize = 10.sp) }
                            }
                        }
                    }
                }
                val reactions = reactionCounts[message.id].orEmpty()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.senderId == currentUserId) Arrangement.End else Arrangement.Start) {
                    listOf("❤️", "👍", "😂", "😮", "😢", "🔥").forEach { emoji ->
                        val count = reactions[emoji] ?: 0
                        TextButton(onClick = {
                            scope.launch {
                                val changed = withContext(Dispatchers.IO) { SupabaseChat.toggleMessageReaction(accessToken, message.id, currentUserId, emoji) }
                                if (changed.success) {
                                    val refreshed = withContext(Dispatchers.IO) { SupabaseChat.loadMessageReactions(accessToken, messages.map { it.id }) }
                                    if (refreshed.success) reactionCounts = refreshed.value.orEmpty()
                                }
                            }
                        }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp), modifier = Modifier.height(27.dp)) {
                            Text(if (count > 0) "$emoji $count" else emoji, fontSize = 11.sp, color = if (count > 0) Cyan else Muted)
                        }
                    }
                }
                if (message.senderId == currentUserId) {
                    val receipts = messageReceipts[message.id].orEmpty()
                    if (receipts.isNotEmpty()) {
                        val latestReadAt = receipts.maxByOrNull { it.readAt }?.readAt.orEmpty()
                        val readTime = runCatching {
                            SimpleDateFormat("HH:mm", Locale.getDefault())
                                .format(Date.from(java.time.Instant.parse(latestReadAt)))
                        }.getOrDefault("")
                        val receiptLabel = if (chat.isGroup) {
                            "Прочитали: " + receipts.map { it.displayName }.distinct().joinToString(", ")
                        } else {
                            "✓✓ Прочитано"
                        }
                        Text(
                            if (readTime.isBlank()) receiptLabel else "$receiptLabel · $readTime",
                            color = Cyan,
                            fontSize = 10.sp,
                            maxLines = 2,
                            modifier = Modifier.widthIn(max = 300.dp).padding(end = 8.dp, top = 2.dp)
                        )
                    } else {
                        Text(
                            "Не прочитано",
                            color = Muted,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(end = 8.dp, top = 2.dp)
                        )
                    }
                }
                }
            }
        }
        if (!chatIsAtBottom && initialChatScrollDone) {
            androidx.compose.material3.SmallFloatingActionButton(
                onClick = {
                    val lastIndex = messageListState.layoutInfo.totalItemsCount - 1
                    if (lastIndex >= 0) scope.launch { messageListState.animateScrollToItem(lastIndex) }
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 18.dp),
                containerColor = Accent,
                contentColor = Color.White
            ) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Прокрутить вниз")
            }
        }
        }
        if (forwardingMessage != null) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { forwardingMessage = null },
                title = { Text("Переслать сообщение") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Выбери чат:", color = Muted, fontSize = 12.sp)
                        availableChats.filter { it.id != chat.id }.forEach { target ->
                            TextButton(
                                onClick = {
                                    val source = forwardingMessage ?: return@TextButton
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) { SupabaseChat.forwardMessage(accessToken, target.id, currentUserId, source) }
                                        recordNotice = if (result.success) "Сообщение переслано в «${target.title}»." else result.message
                                        forwardingMessage = null
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(target.title, color = Color.White, maxLines = 1) }
                        }
                        if (availableChats.none { it.id != chat.id }) Text("Нет других чатов для пересылки.", color = Muted)
                    }
                },
                confirmButton = { TextButton(onClick = { forwardingMessage = null }) { Text("Закрыть") } }
            )
        }
        if (editingMessage != null) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { editingMessage = null },
                title = { Text("Изменить сообщение") },
                text = { OutlinedTextField(value = editMessageText, onValueChange = { editMessageText = it.take(10000) }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 6) },
                confirmButton = {
                    TextButton(onClick = {
                        val target = editingMessage ?: return@TextButton
                        val newText = editMessageText.trim()
                        if (newText.isNotEmpty()) scope.launch {
                            val result = withContext(Dispatchers.IO) { SupabaseChat.editMessage(accessToken, chat.id, target.id, newText) }
                            recordNotice = if (result.success) "Сообщение изменено. Обнови чат, чтобы увидеть результат." else result.message
                            editingMessage = null
                        }
                    }, enabled = editMessageText.trim().isNotEmpty()) { Text("Сохранить") }
                },
                dismissButton = { TextButton(onClick = { editingMessage = null }) { Text("Отмена") } }
            )
        }
        if (!imagePreviewUrl.isNullOrBlank()) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { imagePreviewUrl = null }) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFF080E1B)).padding(12.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(imagePreviewName, color = Color.White, fontSize = 13.sp,
                            modifier = Modifier.weight(1f), maxLines = 1)
                        TextButton(onClick = { imagePreviewUrl = null }) {
                            Text("Закрыть", color = Cyan)
                        }
                    }
                    AsyncImage(
                        model = imagePreviewUrl,
                        contentDescription = imagePreviewName,
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }
            }
        }
        if (recording) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 5.dp)
                    .height(38.dp).clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF182338)).padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("●", color = Color(0xFFFF6577), fontSize = 10.sp)
                repeat(36) { index ->
                    val seed = ((index * 17 + voiceAmplitude / 180 + 11) % 23)
                    val level = (voiceAmplitude / 1050f).coerceIn(0f, 1f)
                    val height = (5f + seed * 0.55f * (0.22f + level)).coerceIn(5f, 20f)
                    Box(Modifier.weight(1f).height(height.dp).clip(RoundedCornerShape(3.dp))
                        .background(if (index < 18) Cyan else Accent))
                }
                Text("LIVE", color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (recordNotice.isNotBlank()) Text(recordNotice, color = if (recording) Color(0xFFFFC477) else Muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 18.dp))
        if (replyingToMessage != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1B2A40)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Ответ на сообщение", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    Text(replyingToMessage.body.ifBlank { "Вложение" }, color = Color.White, fontSize = 11.sp, maxLines = 1)
                }
                IconButton(onClick = { onReplyMessage(null) }) { Icon(Icons.Default.Close, "Отменить ответ", tint = Muted) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(24.dp)).background(Panel).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { requestVideoMessage() }, enabled = !recording) {
                Icon(Icons.Default.Videocam, "Записать видеосообщение", tint = Accent)
            }
            IconButton(onClick = { showPollDialog = true }, enabled = !recording) { Text("📊", fontSize = 19.sp) }
            IconButton(onClick = {
                scheduledNotice = ""
                scheduledForInput = ""
                showScheduledDialog = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) { SupabaseChat.listScheduledMessages(accessToken, chat.id) }
                    if (result.success) scheduledItems = result.value.orEmpty() else scheduledNotice = result.message
                }
            }, enabled = !recording) { Text("🕒", fontSize = 19.sp) }
            IconButton(onClick = onToggleSilentSend, enabled = !recording) { Text(if (silentSendEnabled) "🔕" else "🔔", fontSize = 18.sp) }
            IconButton(onClick = { attachmentPicker.launch("*/*") }, enabled = !recording) { Icon(Icons.Default.AttachFile, "Прикрепить файл", tint = Cyan) }
            OutlinedTextField(value = draft, onValueChange = onDraft, modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…", color = Muted) }, singleLine = true, shape = RoundedCornerShape(22.dp), enabled = !recording)
            IconButton(
                onClick = { if (!recording) microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO) },
                enabled = !recording && !sendingMessage
            ) {
                Icon(Icons.Default.Mic, "Записать голосовое", tint = Cyan)
            }
            IconButton(
                onClick = { if (recording) finishVoiceAndSend() else onSend() },
                enabled = !sendingMessage && (recording || draft.isNotBlank())
            ) {
                Icon(Icons.Default.Send, if (recording) "Завершить запись и отправить голосовое" else if (sendingMessage) "Отправка" else "Отправить",
                    tint = if (sendingMessage) Muted else Cyan)
            }
        }
    }
    if (showScheduledDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!scheduledBusy) showScheduledDialog = false },
            title = { Text("Отложенное сообщение") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Время в ISO 8601 с часовым поясом, например 2026-12-24T18:30:00+03:00.", color = Muted, fontSize = 12.sp)
                    OutlinedTextField(value = scheduledForInput, onValueChange = { scheduledForInput = it }, label = { Text("Дата и время") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    scheduledItems.take(5).forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(item.body, maxLines = 1, color = Color.White, fontSize = 12.sp)
                                Text(item.scheduledFor, color = Muted, fontSize = 10.sp)
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) { SupabaseChat.cancelScheduledMessage(accessToken, item.id) }
                                    if (result.success) scheduledItems = scheduledItems.filterNot { it.id == item.id } else scheduledNotice = result.message
                                }
                            }) { Text("Отменить") }
                        }
                    }
                    if (scheduledNotice.isNotBlank()) Text(scheduledNotice, color = Color(0xFFFF9A9A), fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = !scheduledBusy && draft.isNotBlank(), onClick = {
                    val instant = runCatching { java.time.OffsetDateTime.parse(scheduledForInput.trim()).toInstant() }.getOrNull()
                    if (instant == null || !instant.isAfter(java.time.Instant.now())) {
                        scheduledNotice = "Укажи корректное будущее время с часовым поясом."
                    } else {
                        scheduledBusy = true
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) { SupabaseChat.scheduleMessage(accessToken, chat.id, currentUserId, draft, scheduledForInput.trim(), replyingToMessage?.id) }
                                if (result.success) {
                                    onDraft("")
                                    onReplyMessage(null)
                                    result.value?.let { scheduledItems = scheduledItems + it }
                                    scheduledNotice = "Сообщение добавлено в расписание."
                                } else scheduledNotice = result.message
                            } finally { scheduledBusy = false }
                        }
                    }
                }) { Text(if (scheduledBusy) "Сохраняю…" else "Запланировать") }
            },
            dismissButton = { TextButton(onClick = { showScheduledDialog = false }) { Text("Закрыть") } }
        )
    }
    if (showPollDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showPollDialog = false },
            title = { Text("Новый опрос") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = pollQuestion, onValueChange = { pollQuestion = it.take(300) },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Вопрос") }, singleLine = false)
                    pollOptions.forEachIndexed { index, option ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = option,
                                onValueChange = { value -> pollOptions = pollOptions.toMutableList().also { it[index] = value.take(120) } },
                                modifier = Modifier.weight(1f), label = { Text("Вариант ${index + 1}") }, singleLine = true)
                            if (pollOptions.size > 2) IconButton(onClick = { pollOptions = pollOptions.filterIndexed { i, _ -> i != index } }) {
                                Icon(Icons.Default.Close, "Удалить вариант", tint = Muted)
                            }
                        }
                    }
                    TextButton(onClick = { if (pollOptions.size < 10) pollOptions = pollOptions + "" }, enabled = pollOptions.size < 10) {
                        Text("＋ Добавить вариант", color = Cyan)
                    }
                    Text("Один голос на участника. Голос можно изменить.", color = Muted, fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val question = pollQuestion.trim()
                    val options = pollOptions.map { it.trim() }
                    if (question.length < 2 || options.size !in 2..10 || options.any { it.isBlank() } ||
                        options.distinctBy { it.lowercase() }.size != options.size) {
                        recordNotice = "Заполни вопрос и все разные варианты ответа."
                    } else {
                        showPollDialog = false
                        scope.launch {
                            val created = withContext(Dispatchers.IO) {
                                SupabaseChat.createPoll(accessToken, chat.id, currentUserId, question, options)
                            }
                            recordNotice = if (created.success) "Опрос отправлен." else created.message
                            if (created.success) { pollQuestion = ""; pollOptions = listOf("", "") }
                        }
                    }
                }) { Text("Отправить") }
            },
            dismissButton = { TextButton(onClick = { showPollDialog = false }) { Text("Отмена") } }
        )
    }
    if (showVideoRecorder) {
        VideoMessageRecorder(
            onClose = { showVideoRecorder = false },
            onRecorded = { uri ->
                showVideoRecorder = false
                recordNotice = ""
                onAttach(uri)
            }
        )
    }
}

@Composable
private fun PollMessageBubble(message: NexMessage, votes: List<NexPollVote>, currentUserId: String, onVote: (Int) -> Unit) {
    val parsed = remember(message.id, message.body) { runCatching { org.json.JSONObject(message.body) }.getOrNull() }
    val question = parsed?.optString("question").orEmpty().ifBlank { "Опрос" }
    val options = remember(message.id, message.body) {
        val array = parsed?.optJSONArray("options") ?: org.json.JSONArray()
        (0 until array.length()).map { array.optString(it) }
    }
    val selected = votes.firstOrNull { it.userId == currentUserId }?.optionIndex
    val total = votes.size
    Column(Modifier.widthIn(max = 310.dp).clip(RoundedCornerShape(18.dp))
        .liquidGlass(RoundedCornerShape(18.dp)).padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("📊 ОПРОС", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Text(question, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        options.forEachIndexed { index, option ->
            val count = votes.count { it.optionIndex == index }
            val percent = if (total == 0) 0 else count * 100 / total
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .background(if (selected == index) Color(0x443D8BFF) else Panel)
                .clickable { onVote(index) }.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (selected == index) "● " else "○ ", color = Cyan)
                    Text(option, color = Color.White, modifier = Modifier.weight(1f), fontSize = 13.sp)
                    if (total > 0) Text("$percent% · $count", color = Muted, fontSize = 10.sp)
                }
                if (total > 0) androidx.compose.material3.LinearProgressIndicator(
                    progress = percent / 100f,
                    modifier = Modifier.fillMaxWidth().padding(top = 5.dp).height(3.dp),
                    color = Cyan, trackColor = Color.White.copy(alpha = 0.12f)
                )
            }
        }
        Text("$total голосов · нажми, чтобы проголосовать или изменить ответ", color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun CallHistoryScreen(
    history: List<NexCallHistory>,
    chats: List<NexChat>,
    currentUserId: String,
    onBack: () -> Unit,
    onOpenChat: (NexChat) -> Unit,
    onCallBack: (NexChat, Boolean) -> Unit
) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
            Text("Звонки", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        }
        if (history.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("История звонков пока пуста", color = Muted)
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
                items(history, key = { it.callId }) { call ->
                    val chat = chats.firstOrNull { it.id == call.chatId }
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = chat != null) { if (chat != null) onOpenChat(chat) }
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(44.dp).clip(CircleShape).background(Panel), contentAlignment = Alignment.Center) {
                            Icon(if (call.mediaType == "video") Icons.Default.Videocam else Icons.Default.Call,
                                null, tint = if (call.callerId == currentUserId) Cyan else Green)
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(chat?.title ?: "Чат", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(callHistoryDescription(call, currentUserId), color = Muted, fontSize = 11.sp)
                            Text(call.startedAt.replace("T", " ").take(16), color = Muted, fontSize = 10.sp)
                        }
                        Text(callDuration(call.durationSeconds), color = Muted, fontSize = 11.sp)
                        IconButton(
                            onClick = { if (chat != null) onCallBack(chat, call.mediaType == "video") },
                            enabled = chat != null
                        ) {
                            Icon(
                                if (call.mediaType == "video") Icons.Default.Videocam else Icons.Default.Call,
                                "Перезвонить",
                                tint = if (chat != null) Cyan else Muted
                            )
                        }
                    }
                    HorizontalDivider(color = Color(0xFF1B2638))
                }
            }
        }
    }
}

@Composable
private fun CallHistoryRow(call: NexCallHistory, currentUserId: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(if (call.mediaType == "video") Icons.Default.Videocam else Icons.Default.Call,
            null, tint = if (call.callerId == currentUserId) Cyan else Green)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(if (call.callerId == currentUserId) "Исходящий звонок" else "Входящий звонок",
                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(callHistoryDescription(call, currentUserId), color = Muted, fontSize = 10.sp)
        }
        Text(callDuration(call.durationSeconds), color = Muted, fontSize = 10.sp)
    }
}

private fun callHistoryDescription(call: NexCallHistory, currentUserId: String): String {
    val status = when (call.status) {
        "completed" -> "Завершён"
        "missed" -> "Пропущен"
        "rejected" -> "Отклонён"
        "cancelled" -> "Отменён"
        "failed" -> "Не состоялся"
        "ongoing", "ringing" -> "Не завершён"
        else -> call.status
    }
    val kind = if (call.mediaType == "video") "Видеозвонок" else "Аудиозвонок"
    return "$kind · $status"
}

private fun callDuration(seconds: Long): String {
    if (seconds <= 0) return ""
    val minutes = seconds / 60
    val remainder = seconds % 60
    return "%02d:%02d".format(minutes, remainder)
}

@Composable
private fun CallScreen(
    title: String,
    video: Boolean,
    groupCall: Boolean,
    currentUserId: String,
    groupParticipants: List<NexGroupCallParticipant>,
    groupPeerStates: Map<String, String>,
    groupMemberNames: Map<String, String>,
    groupRemoteTracks: Map<String, VideoTrack>,
    incoming: Boolean,
    accepted: Boolean,
    status: String,
    remoteVideoTrack: VideoTrack?,
    eglContext: EglBase.Context?,
    microphoneEnabled: Boolean,
    cameraEnabled: Boolean,
    loudspeakerEnabled: Boolean,
    onToggleMicrophone: () -> Unit,
    onToggleCamera: () -> Unit,
    onToggleLoudspeaker: () -> Unit,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onHangup: () -> Unit
) {
    val dark = Color(0xFF090E1C)
    val card = Color(0xFF171F33)
    val green = Color(0xFF27C995)
    val red = Color(0xFFE65369)
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0xFF182844), dark, Color(0xFF070B14)))
        )
    ) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (groupCall) "ГРУППОВОЙ ЗВОНОК" else if (video) "ВИДЕОЗВОНОК" else "АУДИОЗВОНОК",
                    color = Color(0xFF9DB4D8), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )
                Text(
                    title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 10.dp)
                )
                Row(
                    Modifier.padding(top = 10.dp).clip(CircleShape).background(Color(0x3327C995)).padding(horizontal = 13.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (accepted) green else Color(0xFFFFC66D)))
                    Text(
                        if (incoming && !accepted) "Входящий вызов" else status,
                        color = Color(0xFFD6E6F7), fontSize = 12.sp,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }

            if (groupCall && accepted) {
                Column(Modifier.fillMaxWidth().weight(1f).padding(vertical = 18.dp)) {
                    Text("УЧАСТНИКИ · ${groupParticipants.size}", color = Color(0xFF9DB4D8), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                    LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(groupParticipants, key = { it.userId }) { participant ->
                            val isSelf = participant.userId == currentUserId
                            val name = if (isSelf) "Вы" else groupMemberNames[participant.userId] ?: "Участник ${participant.userId.take(6)}"
                            val state = if (isSelf) "Вы в звонке" else groupPeerStates[participant.userId] ?: when (participant.status) {
                                "invited" -> "Ожидает ответа"
                                "joined" -> "Подключается…"
                                "declined" -> "Отклонил приглашение"
                                "missed" -> "Не ответил"
                                "left" -> "Покинул звонок"
                                else -> participant.status
                            }
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(card).padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(44.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Accent, Cyan))), contentAlignment = Alignment.Center) {
                                        Text(name.take(1).uppercase(), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                        Text(name, color = Color.White, fontWeight = FontWeight.SemiBold)
                                        Text(state, color = Color(0xFF9DAAC0), fontSize = 12.sp)
                                    }
                                    Box(Modifier.size(9.dp).clip(CircleShape).background(if (state == "Подключён" || state == "Вы в звонке") green else Color(0xFF8794A9)))
                                }
                                val participantTrack = groupRemoteTracks[participant.userId]
                                if (video && participantTrack != null && eglContext != null) {
                                    Box(Modifier.fillMaxWidth().height(170.dp).padding(top = 10.dp).clip(RoundedCornerShape(16.dp)).background(dark)) {
                                        RemoteVideoSurface(participantTrack, eglContext, Modifier.fillMaxSize())
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (video && accepted) {
                Box(
                    Modifier.fillMaxWidth().weight(1f).padding(vertical = 22.dp)
                        .clip(RoundedCornerShape(28.dp)).background(card),
                    contentAlignment = Alignment.Center
                ) {
                    if (remoteVideoTrack != null && eglContext != null) {
                        RemoteVideoSurface(remoteVideoTrack, eglContext, Modifier.fillMaxSize())
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Videocam, null, tint = Color(0xFF9DB4D8), modifier = Modifier.size(42.dp))
                            Text("Ожидаем видео собеседника…", color = Color(0xFFB5C2D5), fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                        }
                    }
                }
            } else {
                Column(
                    Modifier.weight(1f).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        Modifier.size(204.dp).clip(CircleShape).background(Color(0x2227C995)),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(Modifier.size(166.dp).clip(CircleShape).background(Color(0x3327C995)), contentAlignment = Alignment.Center) {
                            Box(
                                Modifier.size(132.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Accent, Cyan))),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(title.take(1).uppercase(), color = Color.White, fontSize = 54.sp, fontWeight = FontWeight.Light)
                            }
                        }
                    }
                    Text(
                        if (incoming && !accepted) "Вам звонят" else if (!accepted) "Вызов" else if (status == "Соединение установлено" || status.startsWith("Групповой звонок: есть подключённые")) "Соединение активно" else if (status.startsWith("Не удалось") || status.startsWith("Ошибка") || status.startsWith("Соединение прервано")) "Нет соединения" else "Устанавливаем соединение…",
                        color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 26.dp)
                    )
                    Text(if (video) "Видео и звук" else "Защищённый аудиозвонок", color = Color(0xFF9DAAC0), fontSize = 13.sp, modifier = Modifier.padding(top = 7.dp))
                }
            }

            if (incoming && !accepted) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Button(
                        onClick = onReject, modifier = Modifier.weight(1f).height(58.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = red)
                    ) {
                        Text("×", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Text("Отклонить", fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = onAccept, modifier = Modifier.weight(1f).height(58.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = green)
                    ) {
                        Icon(Icons.Default.Call, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Ответить", fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                if (accepted) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(card).padding(horizontal = 8.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(onClick = onToggleMicrophone, shape = CircleShape, colors = ButtonDefaults.outlinedButtonColors(contentColor = if (microphoneEnabled) Color.White else Color(0xFFFF8795))) {
                            Icon(Icons.Default.Mic, contentDescription = null)
                            Spacer(Modifier.width(5.dp))
                            Text(if (microphoneEnabled) "Микрофон" else "Выкл.")
                        }
                        if (video) {
                            OutlinedButton(onClick = onToggleCamera, shape = CircleShape, colors = ButtonDefaults.outlinedButtonColors(contentColor = if (cameraEnabled) Color.White else Color(0xFFFF8795))) {
                                Icon(Icons.Default.Videocam, contentDescription = null)
                                Spacer(Modifier.width(5.dp))
                                Text(if (cameraEnabled) "Камера" else "Выкл.")
                            }
                        }
                        OutlinedButton(onClick = onToggleLoudspeaker, shape = CircleShape, colors = ButtonDefaults.outlinedButtonColors(contentColor = if (loudspeakerEnabled) Cyan else Color.White)) {
                            Icon(Icons.Default.Call, contentDescription = null)
                            Spacer(Modifier.width(5.dp))
                            Text(if (loudspeakerEnabled) "Динамик" else "Телефон")
                        }
                    }
                }
                Button(
                    onClick = onHangup, modifier = Modifier.fillMaxWidth().height(58.dp).padding(top = 4.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = red)
                ) {
                    Text("×", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(9.dp))
                    Text("Завершить звонок", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun RemoteVideoSurface(
    track: VideoTrack,
    eglContext: EglBase.Context,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var renderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    AndroidView(
        modifier = modifier,
        factory = {
            SurfaceViewRenderer(context).apply {
                init(eglContext, null)
                setEnableHardwareScaler(true)
                setMirror(false)
                renderer = this
            }
        }
    )
    DisposableEffect(track, renderer) {
        val target = renderer
        if (target != null) track.addSink(target)
        onDispose {
            if (target != null) runCatching { track.removeSink(target) }
        }
    }
    DisposableEffect(renderer) {
        onDispose { runCatching { renderer?.release() } }
    }
}

@Composable
private fun FileAttachmentBubble(
    message: NexMessage,
    outgoing: Boolean,
    onClick: () -> Unit
) {
    val mime = message.attachmentMime.orEmpty()
    val name = message.attachmentName?.takeIf { it.isNotBlank() } ?: "Вложение"
    val extension = name.substringAfterLast('.', "").uppercase().takeIf { it.isNotBlank() } ?: "FILE"
    val category = when {
        mime == "application/pdf" || extension == "PDF" -> "Документ PDF"
        mime.startsWith("text/") -> "Текстовый файл"
        mime.contains("word") || extension in listOf("DOC", "DOCX") -> "Документ"
        mime.contains("spreadsheet") || extension in listOf("XLS", "XLSX", "CSV") -> "Таблица"
        mime.contains("zip") || extension in listOf("ZIP", "RAR", "7Z") -> "Архив"
        else -> "Файл · $extension"
    }
    val sizeLabel = message.attachmentSize?.takeIf { it > 0 }?.let { bytes ->
        when {
            bytes >= 1024L * 1024L -> "%.1f МБ".format(bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> "%.0f КБ".format(bytes / 1024.0)
            else -> "$bytes Б"
        }
    } ?: "Размер не указан"
    Row(
        Modifier.widthIn(min = 210.dp, max = 290.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(if (outgoing) Color(0xFF253B70) else Panel)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(13.dp))
                .background(Color.White.copy(alpha = .09f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                when {
                    extension == "PDF" -> "PDF"
                    extension in listOf("DOC", "DOCX") -> "DOC"
                    extension in listOf("XLS", "XLSX", "CSV") -> "XLS"
                    extension in listOf("ZIP", "RAR", "7Z") -> "ZIP"
                    else -> "FILE"
                },
                color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold
            )
        }
        Column(Modifier.weight(1f).padding(start = 11.dp)) {
            Text(name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
            Text("$category · $sizeLabel", color = Muted, fontSize = 10.sp, maxLines = 2)
            Text("Нажми, чтобы открыть", color = Cyan, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
        }
    }
}

@Composable
private fun CircularVideoMessage(message: NexMessage, accessToken: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val signedResult by produceState<ChatApiResult<String>?>(null, message.attachmentPath, accessToken) {
        value = withContext(Dispatchers.IO) {
            SupabaseChat.createChatMediaSignedUrl(accessToken, message.attachmentPath!!)
        }
    }
    val signedUrl = signedResult?.value
    var showPlayer by remember(message.id) { mutableStateOf(false) }
    var failed by remember(message.id) { mutableStateOf(false) }
    val player = remember(message.id, signedUrl) {
        if (signedUrl.isNullOrBlank()) null else runCatching {
            androidx.media3.exoplayer.ExoPlayer.Builder(context).build().apply {
                setMediaItem(androidx.media3.common.MediaItem.fromUri(signedUrl))
                addListener(object : androidx.media3.common.Player.Listener {
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) { failed = true }
                })
                prepare()
            }
        }.getOrNull()
    }
    LaunchedEffect(showPlayer, player) {
        if (showPlayer) player?.play() else player?.pause()
    }
    DisposableEffect(player) { onDispose { runCatching { player?.release() } } }
    Column(Modifier.width(190.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(176.dp).clip(CircleShape)
                .background(Brush.linearGradient(listOf(Accent, Color(0xFF263D70))))
                .clickable(enabled = player != null) { showPlayer = true },
            contentAlignment = Alignment.Center
        ) {
            if (player != null) {
                AndroidView(
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                    factory = { viewContext ->
                        androidx.media3.ui.PlayerView(viewContext).apply {
                            this.player = player
                            useController = false
                            resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        }
                    },
                    update = { it.player = player }
                )
            }
            Box(Modifier.align(Alignment.Center).size(54.dp).clip(CircleShape)
                .background(Color(0x99050A14)), contentAlignment = Alignment.Center) {
                Text(if (failed) "!" else if (player == null) "…" else "▶",
                    color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(
            when {
                failed -> "Ошибка воспроизведения видео"
                signedResult == null -> "Получаю видео…"
                signedUrl.isNullOrBlank() -> signedResult?.message ?: "Видео недоступно"
                player == null -> "Не удалось открыть видео"
                else -> "Нажми, чтобы посмотреть"
            },
            color = if (failed || (signedResult != null && signedUrl.isNullOrBlank())) Color(0xFFFF9292) else Muted,
            fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp), maxLines = 2
        )
    }
    if (showPlayer && player != null) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showPlayer = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(18.dp).clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF080E1B)).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(message.attachmentName ?: "Видеосообщение", color = Color.White,
                        modifier = Modifier.weight(1f), maxLines = 1)
                    TextButton(onClick = { showPlayer = false }) {
                        Text("Закрыть", color = Cyan)
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape).background(Color.Black),
                    factory = { viewContext ->
                        androidx.media3.ui.PlayerView(viewContext).apply {
                            this.player = player
                            useController = true
                            resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        }
                    },
                    update = { it.player = player }
                )
                Text("Видеосообщение", color = Muted, fontSize = 11.sp,
                    modifier = Modifier.padding(top = 10.dp))
            }
        }
    }
}

@Composable
private fun AudioMessageBubble(message: NexMessage, accessToken: String) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var player by remember(message.id) { mutableStateOf<androidx.media3.exoplayer.ExoPlayer?>(null) }
    var playing by remember(message.id) { mutableStateOf(false) }
    var loading by remember(message.id) { mutableStateOf(false) }
    var error by remember(message.id) { mutableStateOf("") }
    var durationMs by remember(message.id) { mutableStateOf(0) }
    var positionMs by remember(message.id) { mutableStateOf(0) }
    var transcript by remember(message.id) { mutableStateOf(VoiceTranscriptStore.get(context, message.id)) }
    var transcribing by remember(message.id) { mutableStateOf(false) }
    var transcriptionStatus by remember(message.id) { mutableStateOf("") }
    var transcriptionError by remember(message.id) { mutableStateOf("") }
    // Reuse the signed URL for playback and transcription in this message bubble.
    var signedAudioUrl by remember(message.id) { mutableStateOf<String?>(null) }
    val bars = listOf(8, 15, 11, 20, 13, 24, 16, 10, 19, 25, 14, 21, 12, 18, 9, 22, 15, 11, 20, 13, 24, 16, 10, 18)

    LaunchedEffect(playing, player) {
        while (playing && player != null) {
            positionMs = runCatching { player?.currentPosition?.toInt() ?: 0 }.getOrDefault(0)
            delay(180)
        }
    }
    DisposableEffect(player) {
        onDispose { runCatching { player?.release() } }
    }
    val progress = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    fun timeLabel(ms: Int): String {
        val seconds = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }

    Column(Modifier.widthIn(min = 220.dp, max = 285.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Panel).padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                enabled = !loading,
                onClick = {
                    if (playing) {
                        runCatching { player?.pause() }
                        playing = false
                    } else if (player != null) {
                        runCatching {
                            if (durationMs > 0 && positionMs >= durationMs) player?.seekTo(0)
                            player?.play()
                        }.onFailure {
                            error = "Не удалось запустить воспроизведение"
                        }
                    } else {
                        scope.launch {
                            loading = true
                            error = ""
                            try {
                                val audioUrl = signedAudioUrl ?: withContext(Dispatchers.IO) {
                                    val signed = SupabaseChat.createChatMediaSignedUrl(accessToken, message.attachmentPath!!)
                                    if (!signed.success) throw IllegalStateException(signed.message)
                                    signed.value ?: throw IllegalStateException("Не удалось получить ссылку на аудио.")
                                }.also { signedAudioUrl = it }

                                // Download the short voice note to app cache first.
                                // This avoids indefinite ExoPlayer buffering through the API proxy.
                                loading = true
                                val localAudio = withContext(Dispatchers.IO) {
                                    val downloaded = SupabaseChat.downloadChatMediaForPlayback(context, audioUrl, message.id, message.attachmentMime, message.attachmentName)
                                    if (!downloaded.success) throw IllegalStateException(downloaded.message)
                                    downloaded.value ?: throw IllegalStateException("Не удалось сохранить аудио для воспроизведения.")
                                }
                                val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
                                    .setConnectTimeoutMs(15000)
                                    .setReadTimeoutMs(30000)
                                    .setAllowCrossProtocolRedirects(true)
                                    .setUserAgent("NEXCHAT-Android")
                                val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
                                    .setBufferDurationsMs(500, 3000, 250, 500)
                                    .build()
                                val exo = androidx.media3.exoplayer.ExoPlayer.Builder(context)
                                    .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(httpFactory))
                                    .setLoadControl(loadControl)
                                    .build()
                                player = exo
                                exo.addListener(object : androidx.media3.common.Player.Listener {
                                    override fun onPlaybackStateChanged(state: Int) {
                                        if (state == androidx.media3.common.Player.STATE_BUFFERING) {
                                            loading = true
                                        } else if (state == androidx.media3.common.Player.STATE_READY) {
                                            durationMs = exo.duration.takeIf { it > 0L }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: 0
                                            loading = false
                                        } else if (state == androidx.media3.common.Player.STATE_IDLE) {
                                            loading = false
                                        } else if (state == androidx.media3.common.Player.STATE_ENDED) {
                                            playing = false
                                            positionMs = durationMs
                                            exo.seekTo(0)
                                        }
                                    }
                                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                                        playing = isPlaying
                                    }
                                    override fun onPlayerError(playbackError: androidx.media3.common.PlaybackException) {
                                        loading = false
                                        playing = false
                                        error = "Не удалось воспроизвести аудио: " + playbackError.errorCodeName
                                        runCatching { exo.release() }
                                        if (player === exo) player = null
                                    }
                                })
                                val mediaItem = androidx.media3.common.MediaItem.Builder()
                                    .setUri(Uri.fromFile(localAudio))
                                    .apply {
                                        message.attachmentMime?.substringBefore(";")?.trim()?.takeIf { it.startsWith("audio/") }?.let { setMimeType(it) }
                                    }
                                    .build()
                                exo.setMediaItem(mediaItem)
                                exo.prepare()
                                exo.playWhenReady = true
                                scope.launch {
                                    delay(30_000L)
                                    if (player === exo && exo.playbackState == androidx.media3.common.Player.STATE_BUFFERING) {
                                        loading = false
                                        playing = false
                                        error = "Не удалось подготовить аудио за 30 секунд. Попробуй ещё раз."
                                        runCatching { exo.stop(); exo.release() }
                                        player = null
                                    }
                                }
                            } catch (failure: Exception) {
                                loading = false
                                playing = false
                                error = failure.message?.takeIf { it.isNotBlank() } ?: "Не удалось загрузить аудио"
                                runCatching { player?.release() }
                                player = null
                            }
                        }
                    }
                }
            ) {
                Box(Modifier.size(42.dp).clip(CircleShape).background(Accent), contentAlignment = Alignment.Center) {
                    Text(if (loading) "…" else if (playing) "Ⅱ" else "▶", color = Color.White, fontSize = 18.sp)
                }
            }
            Column(Modifier.weight(1f).padding(start = 5.dp)) {
                Text("Голосовое сообщение", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    Modifier.fillMaxWidth().height(29.dp).pointerInput(durationMs, player) {
                        detectTapGestures { tap ->
                            if (durationMs > 0 && player != null) {
                                val fraction = (tap.x / size.width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                                val target = (durationMs * fraction).toInt()
                                runCatching { player?.seekTo(target.toLong()) }
                                positionMs = target
                            }
                        }
                    },
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    bars.forEachIndexed { index, height ->
                        Box(
                            Modifier.weight(1f).height(height.dp).clip(RoundedCornerShape(3.dp))
                                .background(if (index.toFloat() / bars.size < progress) Cyan else Color(0xFF63728D))
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        error.ifBlank { if (loading) "Загрузка…" else if (durationMs > 0) timeLabel(if (playing) positionMs else durationMs) else "0:00" },
                        color = if (error.isBlank()) Muted else Color(0xFFFF8888), fontSize = 10.sp
                    )
                    Spacer(Modifier.weight(1f))
                    Text("NEXCHAT", color = Muted.copy(alpha = .7f), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (transcript.isNullOrBlank()) {
            TextButton(
                enabled = !transcribing,
                onClick = {
                    scope.launch {
                        transcribing = true
                        transcriptionError = ""
                        transcriptionStatus = "Подготавливаю распознавание…"
                        try {
                            val audioUrl = signedAudioUrl ?: withContext(Dispatchers.IO) {
                                val signed = SupabaseChat.createChatMediaSignedUrl(accessToken, message.attachmentPath!!)
                                if (!signed.success) throw IllegalStateException(signed.message)
                                signed.value ?: throw IllegalStateException("Не удалось получить голосовое сообщение.")
                            }.also { signedAudioUrl = it }
                            val result = VoiceTranscriber.transcribe(context, audioUrl) { status ->
                                transcriptionStatus = status
                            }
                            transcript = result
                            VoiceTranscriptStore.save(context, message.id, result)
                            transcriptionStatus = ""
                        } catch (error: Exception) {
                            transcriptionError = error.message?.takeIf { it.isNotBlank() }
                                ?: "Не удалось расшифровать голосовое сообщение."
                            transcriptionStatus = ""
                        } finally {
                            transcribing = false
                        }
                    }
                },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Text(if (transcribing) "Расшифровываю…" else "Расшифровать", color = Cyan, fontSize = 12.sp)
            }
            if (transcribing && transcriptionStatus.isNotBlank()) {
                Text(transcriptionStatus, color = Muted, fontSize = 10.sp)
            }
            if (transcriptionError.isNotBlank()) {
                Text(transcriptionError, color = Color(0xFFFF9292), fontSize = 10.sp)
            }
        } else {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                    .background(Color(0xFF182338)).padding(10.dp)
            ) {
                Text("Расшифровка", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(transcript.orEmpty(), color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp))
                TextButton(
                    onClick = {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(transcript.orEmpty()))
                    },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                ) {
                    Text("Копировать текст", color = Cyan, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun SimplePage(title: String, subtitle: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
            Text(title, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        }
        Text(subtitle, color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
        content()
    }
}

@Composable
private fun InfoCard(title: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).liquidGlass(RoundedCornerShape(18.dp)).padding(16.dp)) {
        Text(title, color = Muted, fontSize = 11.sp)
        Text(value, color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(top = 5.dp))
    }
}

@Composable
private fun Avatar(name: String, size: Int) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Accent, Cyan))), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = Color.White, fontSize = (size / 2.5).sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun GradientButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(18.dp))
            .background(Brush.horizontalGradient(listOf(Accent, Cyan)))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontWeight = FontWeight.Bold)
    }
}
