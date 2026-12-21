package ru.nexchat.app

import org.json.JSONObject
import org.webrtc.PeerConnection
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches short-lived TURN REST credentials from the authenticated NEXCHAT API.
 * The shared TURN secret never leaves the server.
 */
object NexTurnConfig {
    fun load(accessToken: String): List<PeerConnection.IceServer> {
        val fallback = mutableListOf(
            PeerConnection.IceServer.builder("stun:stun.nextcloud.com:443").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun.sipgate.net:3478").createIceServer()
        )
        if (accessToken.isBlank()) return fallback
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
        val connection = (URL("$base/webrtc/turn-credentials").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 7000
            readTimeout = 7000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Accept", "application/json")
            useCaches = false
        }
        return try {
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) return fallback
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val array = json.optJSONArray("iceServers") ?: return fallback
            val result = mutableListOf<PeerConnection.IceServer>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val urls = item.opt("urls")
                val urlList = when (urls) {
                    is String -> listOf(urls)
                    is org.json.JSONArray -> (0 until urls.length()).mapNotNull { urls.optString(it).takeIf(String::isNotBlank) }
                    else -> emptyList()
                }
                val username = item.optString("username")
                val credential = item.optString("credential")
                urlList.forEach { iceUrl ->
                    val builder = PeerConnection.IceServer.builder(iceUrl)
                    if (username.isNotBlank() && credential.isNotBlank()) {
                        builder.setUsername(username).setPassword(credential)
                    }
                    result += builder.createIceServer()
                }
            }
            if (result.isNotEmpty()) result else fallback
        } catch (_: Exception) {
            fallback
        } finally {
            connection.disconnect()
        }
    }
}
