package ru.nexchat.app

import android.content.Context
import org.json.JSONObject
import org.unifiedpush.android.connector.UnifiedPush
import java.net.HttpURLConnection
import java.net.URL

object NexUnifiedPushManager {
    fun unregister(context: Context, accessToken: String) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("nexchat_unified_push", Context.MODE_PRIVATE)
        val endpoint = prefs.getString("endpoint", null)
        if (!endpoint.isNullOrBlank() && accessToken.isNotBlank()) {
            runCatching {
                val payload = JSONObject().put("endpoint", endpoint)
                val connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/push/unregister")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $accessToken")
                    setRequestProperty("Content-Type", "application/json")
                }
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                connection.responseCode
                connection.disconnect()
            }
        }
        prefs.edit().remove("endpoint").apply()
        runCatching { UnifiedPush.unregister(app) }
    }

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
