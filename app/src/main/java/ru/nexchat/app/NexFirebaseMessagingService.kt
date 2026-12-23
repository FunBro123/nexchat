package ru.nexchat.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class NexFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        Thread {
            val refreshed = SessionStore.refresh(applicationContext)
            val session = refreshed.session
            if (refreshed.success && session != null && session.accessToken.isNotBlank()) {
                NexFcmManager.registerToken(applicationContext, session.accessToken, token)
            }
        }.start()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        if (data["type"] != "sync") return
        val chatId = data["chatId"].orEmpty()
        val messageId = data["messageId"].orEmpty()
        if (messageId.isBlank()) return
        getSharedPreferences("nexchat_background", Context.MODE_PRIVATE).edit()
            .putBoolean("push_$messageId", true).apply()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return

        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel("nexchat_messages", "Новые сообщения", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("nexchat_push_chat_id", chatId)
        }
        val pending = PendingIntent.getActivity(
            this, messageId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, "nexchat_messages")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("NEXCHAT")
            .setContentText("У вас новое сообщение")
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        manager.notify((chatId + messageId).hashCode(), notification)
    }
}
