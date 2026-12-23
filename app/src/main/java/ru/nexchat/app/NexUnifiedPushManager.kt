package ru.nexchat.app

import android.content.Context
import org.json.JSONObject
import org.unifiedpush.android.connector.UnifiedPush
import java.net.HttpURLConnection
import java.net.URL

object NexUnifiedPushManager {
    fun registerIfAvailable(context: Context) {
        Thread {
            val publicKey = runCatching {
                val connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/push/config")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val config = JSONObject(body)
                if (config.optBoolean("enabled")) config.optString("vapidPublicKey").takeIf { it.isNotBlank() } else null
            }.getOrNull() ?: return@Thread

            val app = context.applicationContext
            runCatching {
                if (UnifiedPush.getAckDistributor(app) != null) {
                    UnifiedPush.register(app, messageForDistributor = "NEXCHAT", vapid = publicKey)
                } else {
                    UnifiedPush.tryUseCurrentOrDefaultDistributor(app) { success ->
                        if (success) {
                            runCatching {
                                UnifiedPush.register(app, messageForDistributor = "NEXCHAT", vapid = publicKey)
                            }.onFailure { android.util.Log.w("NEXCHAT-PUSH", "UnifiedPush register failed", it) }
                        }
                    }
                }
            }.onFailure { android.util.Log.w("NEXCHAT-PUSH", "UnifiedPush unavailable", it) }
        }.start()
    }
}
