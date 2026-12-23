package ru.nexchat.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NexBackgroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs by lazy { getSharedPreferences("nexchat_background", Context.MODE_PRIVATE) }
    private val manager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onCreate() {
        super.onCreate()
        SupabaseChat.initialize(this)
        createChannels()
        startForeground(FOREGROUND_ID, foregroundNotification())
        scope.launch { monitor() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(
                SERVICE_CHANNEL, "Работа NEXCHAT в фоне", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Поддерживает получение сообщений и входящих звонков" })
            manager.createNotificationChannel(NotificationChannel(
                CALL_CHANNEL, "Входящие звонки", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Уведомления о входящих аудио- и видеозвонках"
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), null)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
            manager.createNotificationChannel(NotificationChannel(
                MESSAGE_CHANNEL, "Новые сообщения", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Новые сообщения в чатах" })
        }
    }

    private fun openAppIntent(): PendingIntent {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(this, MainActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(this, 10, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun foregroundNotification(): Notification =
        NotificationCompat.Builder(this, SERVICE_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("NEXCHAT активен")
            .setContentText("Получение сообщений и входящих звонков")
            .setOngoing(true)
            .setContentIntent(openAppIntent())
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

    private suspend fun monitor() {
        var refreshAt = 0L
        var accessToken = ""
        var userId = ""
        var lastPresenceUpdateAt = 0L
        while (scope.isActive) {
            try {
                val now = System.currentTimeMillis()
                if (accessToken.isBlank() || now >= refreshAt) {
                    val saved = SessionStore.read(this)
                    if (saved == null) {
                        stopSelf()
                        return
                    }
                    val refreshed = SessionStore.refresh(this)
                    val active = refreshed.session
                    if (refreshed.success && active != null) {
                        SessionStore.save(this, active)
                        accessToken = active.accessToken
                        SupabaseChat.setAccessToken(accessToken)
                        val me = SupabaseChat.currentUser(accessToken)
                        userId = me.value?.id.orEmpty()
                        refreshAt = now + 45 * 60 * 1000L
                    } else {
                        accessToken = ""
                        if (refreshed.sessionExpired) {
                            SessionStore.clear(this)
                            stopSelf()
                            return
                        }
                    }
                }

                if (accessToken.isNotBlank() && userId.isNotBlank()) {
                    if (now - lastPresenceUpdateAt >= 30_000L) {
                        SupabaseChat.updateLastSeen(accessToken, userId)
                        lastPresenceUpdateAt = now
                    }
                    val chats = SupabaseChat.listChats(accessToken, userId).value.orEmpty()
                    val chatTitles = chats.associate { it.id to it.title }
                    val calls = SupabaseChat.loadIncomingCallOffers(accessToken, userId)
                    calls.value.orEmpty().forEach { call ->
                        val key = "call_${call.id}"
                        if (!prefs.getBoolean(key, false)) {
                            prefs.edit().putBoolean(key, true).apply()
                            val title = call.payload.optString("title")
                                .takeIf { it.isNotBlank() && it != "null" }
                                ?: chatTitles[call.chatId]
                                ?: if (call.signalType == "group_invite") "Групповой звонок" else "Входящий звонок"
                            val kind = if (call.payload.optBoolean("video")) "Видеозвонок" else "Аудиозвонок"
                            val notification = NotificationCompat.Builder(this, CALL_CHANNEL)
                                .setSmallIcon(android.R.drawable.sym_action_call)
                                .setContentTitle(title)
                                .setContentText("Вам звонят · $kind")
                                .setPriority(NotificationCompat.PRIORITY_MAX)
                                .setCategory(NotificationCompat.CATEGORY_CALL)
                                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                                .setAutoCancel(true)
                                .setContentIntent(openAppIntent())
                                .setFullScreenIntent(openAppIntent(), true)
                                .build()
                            manager.notify(call.id.hashCode(), notification)
                        }
                    }

                    chats.take(30).forEach { chat ->
                        if (!chat.notificationsEnabled) return@forEach
                        val recent = SupabaseChat.loadMessages(accessToken, chat.id).value.orEmpty()
                        val newest = recent.lastOrNull { it.senderId != userId } ?: return@forEach
                        val key = "last_${chat.id}"
                        val previous = prefs.getString(key, null)
                        if (previous == null) {
                            prefs.edit().putString(key, newest.id).apply()
                        } else if (previous != newest.id) {
                            val unseen = recent.filter { it.senderId != userId }
                                .dropWhile { it.id != previous }.drop(1)
                            unseen.takeLast(3).forEach { message ->
                                if (message.silent) return@forEach\n                                val body = message.body.ifBlank { message.attachmentName ?: "Вложение" }
                                val wasPushed = prefs.getBoolean("push_${message.id}", false)
                                if (wasPushed) {
                                    prefs.edit().remove("push_${message.id}").apply()
                                    return@forEach
                                }
                                val notification = NotificationCompat.Builder(this, MESSAGE_CHANNEL)
                                    .setSmallIcon(android.R.drawable.stat_notify_chat)
                                    .setContentTitle(chat.title)
                                    .setContentText(body.take(180))
                                    .setStyle(NotificationCompat.BigTextStyle().bigText(body.take(500)))
                                    .setAutoCancel(true)
                                    .setContentIntent(openAppIntent())
                                    .build()
                                manager.notify((chat.id + message.id).hashCode(), notification)
                            }
                            prefs.edit().putString(key, newest.id).apply()
                        }
                    }
                }
            } catch (_: Exception) {
                // Temporary network loss is retried on the next cycle.
            }
            delay(15_000L)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val FOREGROUND_ID = 8401
        private const val SERVICE_CHANNEL = "nexchat_background_service"
        private const val CALL_CHANNEL = "nexchat_incoming_calls"
        private const val MESSAGE_CHANNEL = "nexchat_messages"

        fun start(context: Context) {
            val intent = Intent(context, NexBackgroundService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }
}
