package ru.nexchat.app

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object NexFcmManager {
    private const val API_BASE_URL = "https://nexchat-main.layero.app"
    private const val PREFS = "nexchat_fcm"
    private const val KEY_TOKEN = "registration_token"

    fun registerIfAvailable(context: Context, accessToken: String) {
        if (accessToken.isBlank()) return
        runCatching {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().token
                .addOnSuccessListener { token -> registerToken(context.applicationContext, accessToken, token) }
                .addOnFailureListener { error -> Log.w("NEXCHAT-FCM", "Could not obtain FCM token", error) }
        }.onFailure { Log.w("NEXCHAT-FCM", "FCM is unavailable", it) }
    }

    fun registerToken(context: Context, accessToken: String, token: String) {
        if (accessToken.isBlank() || token.isBlank()) return
        Thread {
            runCatching {
                val payload = JSONObject().put("token", token)
                val connection = (URL(API_BASE_URL + "/push/fcm/register")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 12_000
                    readTimeout = 12_000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $accessToken")
                    setRequestProperty("Content-Type", "application/json")
                }
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                connection.disconnect()
                if (status in 200..299) {
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString(KEY_TOKEN, token).apply()
                } else {
                    Log.w("NEXCHAT-FCM", "FCM registration rejected: HTTP $status")
                }
            }.onFailure { Log.w("NEXCHAT-FCM", "FCM registration failed", it) }
        }.start()
    }

    fun unregister(context: Context, accessToken: String) {
        val app = context.applicationContext
        val token = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TOKEN, null)
            ?: return
        Thread {
            runCatching {
                val payload = JSONObject().put("token", token)
                val connection = (URL(API_BASE_URL + "/push/fcm/unregister")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $accessToken")
                    setRequestProperty("Content-Type", "application/json")
                }
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                connection.responseCode
                connection.disconnect()
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_TOKEN).apply()
            }.onFailure { Log.w("NEXCHAT-FCM", "FCM unregister failed", it) }
        }.start()
    }
}
