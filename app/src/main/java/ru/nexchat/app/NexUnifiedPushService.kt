package ru.nexchat.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage
import java.net.HttpURLConnection
import java.net.URL

class NexUnifiedPushService : PushService() {
    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        val keySet = endpoint.pubKeySet ?: return
        Thread {
            val context = applicationContext
            val refreshed = SessionStore.refresh(context)
            val session = refreshed.session
            if (!refreshed.success || session == null || session.accessToken.isBlank()) return@Thread
            runCatching {
                val payload = JSONObject()
                    .put("platform", "android_unifiedpush")
                    .put("endpoint", endpoint.url)
                    .put("keys", JSONObject().put("p256dh", keySet.pubKey).put("auth", keySet.auth))
                val connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/push/register")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 12_000
                    readTimeout = 12_000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer \${session.accessToken}")
                    setRequestProperty("Content-Type", "application/json")
                }
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                if (status in 200..299) {
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString(KEY_ENDPOINT, endpoint.url)
                        .apply()
                }
                connection.disconnect()
            }
        }.start()
    }

    override fun onMessage(message: PushMessage, instance: String) {
        if (!message.decrypted) return
        val event = runCatching { JSONObject(String(message.content, Charsets.UTF_8)) }.getOrNull() ?: return
        if (event.optString("type") != "sync") return
        val messageId = event.optString("messageId").takeIf { it.isNotBlank() } ?: return
        val chatId = event.optString("chatId")
        val context = applicationContext
        context.getSharedPreferences("nexchat_background", Context.MODE_PRIVATE).edit()
            .putBoolean("push_\$messageId", true)
            .apply()
        showNotification(context, messageId, chatId)
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        android.util.Log.w("NEXCHAT-PUSH", "UnifiedPush registration failed: \$reason")
    }

    override fun onUnregistered(instance: String) {
        val context = applicationContext
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val endpoint = prefs.getString(KEY_ENDPOINT, null)
        if (!endpoint.isNullOrBlank()) {
            Thread {
                val refreshed = SessionStore.refresh(context)
                val token = refreshed.session?.accessToken
                if (!refreshed.success || token.isNullOrBlank()) return@Thread
                runCatching {
                    val payload = JSONObject().put("endpoint", endpoint)
                    val connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/push/unregister")
                        .openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 10_000
                        readTimeout = 10_000
                        doOutput = true
                        setRequestProperty("Authorization", "Bearer \$token")
                        setRequestProperty("Content-Type", "application/json")
                    }
                    connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    connection.responseCode
                    connection.disconnect()
                }
            }.start()
        }
        prefs.edit().remove(KEY_ENDPOINT).apply()
    }

    override fun onTempUnavailable(instance: String) {
        android.util.Log.w("NEXCHAT-PUSH", "UnifiedPush distributor temporarily unavailable")
    }

    private fun showNotification(context: Context, messageId: String, chatId: String) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Новые сообщения", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("nexchat_push_chat_id", chatId)
        }
        val pending = PendingIntent.getActivity(
            context, messageId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("NEXCHAT")
            .setContentText("У вас новое сообщение")
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        manager.notify((chatId + messageId).hashCode(), notification)
    }

    companion object {
        private const val PREFS = "nexchat_unified_push"
        private const val KEY_ENDPOINT = "endpoint"
        private const val CHANNEL = "nexchat_messages"
    }
}
