package ru.nexchat.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.Locale
import java.time.Instant

data class NexUser(val id: String, val email: String)
data class NexProfile(val username: String, val displayName: String, val avatarPath: String?, val badgeType: String? = null, val badgeLabel: String? = null, val badgePlatform: String? = null)
data class NexSearchUser(val username: String, val displayName: String, val avatarUrl: String?, val isOnline: Boolean = false, val badgeType: String? = null, val badgeLabel: String? = null, val badgePlatform: String? = null)
data class NexAdminProfile(val id: String, val username: String, val displayName: String, val badgeType: String?, val badgeLabel: String?, val badgePlatform: String?)
data class NexChat(val id: String, val title: String, val isGroup: Boolean, val updatedAt: String, val avatarUrl: String? = null, val peerUserId: String? = null, val isOnline: Boolean = false, val isArchived: Boolean = false, val folderName: String? = null, val notificationsEnabled: Boolean = true)
data class NexGroupMember(val userId: String, val username: String, val displayName: String, val isAdmin: Boolean)
data class NexCallSignal(val id: String, val callId: String, val chatId: String, val fromUserId: String, val toUserId: String, val signalType: String, val payload: JSONObject, val createdAt: String)
data class NexGroupCallParticipant(
    val callId: String, val userId: String, val status: String,
    val invitedAt: String, val joinedAt: String?, val leftAt: String?
)
data class NexCallHistory(
    val callId: String, val chatId: String, val callerId: String, val calleeId: String,
    val mediaType: String, val status: String, val startedAt: String,
    val endedAt: String?, val durationSeconds: Long
)
data class NexCommunity(
    val id: String, val ownerId: String, val name: String, val description: String,
    val visibility: String, val createdAt: String
)
data class NexCommunityMember(val communityId: String, val userId: String, val role: String, val joinedAt: String)
data class NexCommunityChannel(
    val id: String, val communityId: String, val name: String, val description: String,
    val isAnnouncement: Boolean, val createdBy: String, val createdAt: String
)
data class NexCommunityMessage(
    val id: String, val channelId: String, val senderId: String, val body: String, val createdAt: String
)
data class NexMessage(
    val id: String,
    val chatId: String,
    val senderId: String,
    val body: String,
    val createdAt: String,
    val messageType: String = "text",
    val attachmentPath: String? = null,
    val attachmentName: String? = null,
    val attachmentMime: String? = null,
    val attachmentSize: Long? = null,
    val editedAt: String? = null,
    val replyToMessageId: String? = null,
    val forwardedFromMessageId: String? = null,
    val silent: Boolean = false,
    val topicId: String? = null
)
data class NexPollVote(val pollMessageId: String, val userId: String, val optionIndex: Int)
data class NexGroupTopic(val id: String, val chatId: String, val name: String, val icon: String = "💬")
data class NexMessageReceipt(
    val messageId: String,
    val userId: String,
    val readAt: String,
    val displayName: String
)
data class ChatApiResult<T>(val success: Boolean, val value: T? = null, val message: String = "")
data class NexStory(val id: String, val ownerId: String, val mediaPath: String, val mediaMime: String, val caption: String, val audience: String, val createdAt: String, val expiresAt: String)

object SupabaseChat {
    @Volatile private var appContext: Context? = null
    @Volatile private var latestAccessToken: String? = null
    private val tokenRefreshLock = Any()

    /**
     * Direct Storage uploads do not go through request(), so they must refresh
     * an expiring access token themselves before opening the upload connection.
     * Supabase Storage rejects expired JWTs with HTTP 400/403 (JWTExpired).
     */
    private fun tokenNeedsRefresh(token: String): Boolean = runCatching {
        val payload = token.split('.').getOrNull(1) ?: return@runCatching true
        val decoded = android.util.Base64.decode(
            payload,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
        val expiresAt = JSONObject(String(decoded, Charsets.UTF_8)).optLong("exp", 0L)
        expiresAt <= Instant.now().epochSecond + 120L
    }.getOrDefault(true)

    private fun accessTokenForStorageUpload(accessToken: String): ChatApiResult<String> {
        var candidate = latestAccessToken?.takeIf { it.isNotBlank() } ?: accessToken
        if (!tokenNeedsRefresh(candidate)) return ChatApiResult(true, candidate)

        val context = appContext
            ?: return ChatApiResult(false, message = "Не удалось обновить сессию перед загрузкой файла.")
        synchronized(tokenRefreshLock) {
            candidate = latestAccessToken?.takeIf { it.isNotBlank() } ?: candidate
            if (!tokenNeedsRefresh(candidate)) return ChatApiResult(true, candidate)

            val refreshed = SessionStore.refresh(context)
            val freshToken = refreshed.session?.accessToken
            if (!refreshed.success || freshToken.isNullOrBlank()) {
                return ChatApiResult(
                    false,
                    message = refreshed.message.ifBlank { "Сессия истекла. Войди в NEXCHAT ещё раз." }
                )
            }
            latestAccessToken = freshToken
            return ChatApiResult(true, freshToken)
        }
    }

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    fun setAccessToken(accessToken: String) {
        if (accessToken.isNotBlank()) latestAccessToken = accessToken
    }

    fun clearAccessToken() {
        latestAccessToken = null
    }

    private fun presenceIsOnline(lastSeenAt: String?): Boolean {
        if (lastSeenAt.isNullOrBlank()) return false
        return runCatching {
            Instant.parse(lastSeenAt).isAfter(Instant.now().minusSeconds(70))
        }.getOrDefault(false)
    }


    fun loadMessageReactions(accessToken: String, messageIds: List<String>): ChatApiResult<Map<String, Map<String, Int>>> {
        return try {
            if (messageIds.isEmpty()) return ChatApiResult(true, emptyMap())
            val ids = messageIds.distinct().joinToString(",")
            val query = "/rest/v1/message_reactions?select=message_id,emoji&message_id=in.($ids)"
            val (code, raw) = request("GET", query, accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val result = mutableMapOf<String, MutableMap<String, Int>>()
            val rows = JSONArray(raw)
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val messageId = row.safeString("message_id")
                val emoji = row.safeString("emoji")
                if (messageId.isNotBlank() && emoji.isNotBlank()) {
                    val counts = result.getOrPut(messageId) { mutableMapOf() }
                    counts[emoji] = (counts[emoji] ?: 0) + 1
                }
            }
            ChatApiResult(true, result)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить реакции.")
        }
    }

    fun toggleMessageReaction(accessToken: String, messageId: String, userId: String, emoji: String): ChatApiResult<Boolean> {
        return try {
            val mid = URLEncoder.encode(messageId, "UTF-8")
            val uid = URLEncoder.encode(userId, "UTF-8")
            val em = URLEncoder.encode(emoji, "UTF-8")
            val (checkCode, existing) = request(
                "GET",
                "/rest/v1/message_reactions?select=message_id&message_id=eq.$mid&user_id=eq.$uid&emoji=eq.$em&limit=1",
                accessToken
            )
            if (checkCode !in 200..299) return ChatApiResult(false, message = errorMessage(checkCode, existing))
            if (JSONArray(existing).length() > 0) {
                val (code, raw) = request(
                    "DELETE",
                    "/rest/v1/message_reactions?message_id=eq.$mid&user_id=eq.$uid&emoji=eq.$em",
                    accessToken,
                    prefer = "return=minimal"
                )
                if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
                else ChatApiResult(true, false)
            } else {
                val body = JSONObject().put("message_id", messageId).put("user_id", userId).put("emoji", emoji).toString()
                val (code, raw) = request("POST", "/rest/v1/message_reactions", accessToken, body, "return=minimal")
                if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
                else ChatApiResult(true, true)
            }
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось изменить реакцию.")
        }
    }

    fun publishTyping(accessToken: String, chatId: String, userId: String): ChatApiResult<Boolean> {
        return try {
            val body = JSONObject()
                .put("chat_id", chatId)
                .put("user_id", userId)
                .put("updated_at", Instant.now().toString())
                .put("expires_at", Instant.now().plusSeconds(8).toString())
                .toString()
            val (code, raw) = request(
                "POST",
                "/rest/v1/chat_typing?on_conflict=chat_id,user_id",
                accessToken,
                body,
                "resolution=merge-duplicates,return=minimal"
            )
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось обновить статус набора текста.")
        }
    }

    fun clearTyping(accessToken: String, chatId: String, userId: String): ChatApiResult<Boolean> {
        return try {
            val chat = URLEncoder.encode(chatId, "UTF-8")
            val user = URLEncoder.encode(userId, "UTF-8")
            val (code, raw) = request(
                "DELETE",
                "/rest/v1/chat_typing?chat_id=eq.$chat&user_id=eq.$user",
                accessToken,
                prefer = "return=minimal"
            )
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось сбросить статус набора текста.")
        }
    }

    fun loadTypingUsers(accessToken: String, chatId: String, currentUserId: String): ChatApiResult<Int> {
        return try {
            val chat = URLEncoder.encode(chatId, "UTF-8")
            val now = URLEncoder.encode(Instant.now().toString(), "UTF-8")
            val me = URLEncoder.encode(currentUserId, "UTF-8")
            val path = "/rest/v1/chat_typing?select=user_id&chat_id=eq.$chat&expires_at=gt.$now&user_id=neq.$me"
            val (code, raw) = request("GET", path, accessToken)
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, JSONArray(raw).length())
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось проверить набор текста.")
        }
    }

    fun updateLastSeen(accessToken: String, userId: String): ChatApiResult<Boolean> {
        return try {
            if (userId.isBlank()) return ChatApiResult(false, message = "Не удалось определить пользователя.")
            val id = URLEncoder.encode(userId, "UTF-8")
            val body = JSONObject().put("last_seen_at", Instant.now().toString()).toString()
            val (code, raw) = request("PATCH", "/rest/v1/profiles?id=eq.$id", accessToken, body, "return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось обновить статус активности.")
        }
    }

    fun getUserPresenceText(accessToken: String, userId: String): ChatApiResult<String> {
        return try {
            if (userId.isBlank()) return ChatApiResult(false, message = "Не удалось определить собеседника.")
            val id = URLEncoder.encode(userId, "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/profiles?select=last_seen_at&id=eq.$id&limit=1", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val item = JSONArray(raw).optJSONObject(0)
                ?: return ChatApiResult(true, "○ Не в сети")
            val lastSeen = item.safeString("last_seen_at")
            if (lastSeen.isBlank()) return ChatApiResult(true, "○ Не в сети")
            val instant = Instant.parse(lastSeen)
            if (instant.isAfter(Instant.now().minusSeconds(70))) {
                ChatApiResult(true, "● В сети")
            } else {
                val local = instant.atZone(java.time.ZoneId.systemDefault())
                val now = java.time.ZonedDateTime.now()
                val label = when {
                    local.toLocalDate() == now.toLocalDate() ->
                        "Был(а) сегодня в " + local.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                    local.toLocalDate() == now.toLocalDate().minusDays(1) ->
                        "Был(а) вчера в " + local.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                    else -> "Был(а) " + local.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm"))
                }
                ChatApiResult(true, label)
            }
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось проверить статус пользователя.")
        }
    }

    // JSONObject.optString() can turn JSON null into the literal string "null".
    // Keep nullable database fields genuinely empty throughout the UI.
    private fun JSONObject.safeString(key: String, fallback: String = ""): String {
        if (isNull(key)) return fallback
        return optString(key, fallback).takeUnless { it.equals("null", ignoreCase = true) } ?: fallback
    }
    private fun request(
        method: String,
        path: String,
        accessToken: String,
        body: String? = null,
        prefer: String? = null
    ): Pair<Int, String> {
        // Prefer the newest token even when a UI coroutine still holds an older
        // AuthSession snapshot.
        val currentToken = latestAccessToken?.takeIf { it.isNotBlank() } ?: accessToken
        val first = requestOnce(method, path, currentToken, body, prefer)
        val error = first.second.lowercase()
        // Supabase/PostgREST may report an expired or invalid exp claim as
        // HTTP 400/401/403 with the exact text:
        // '"exp" claim timestamp check failed'. Treat it as an auth failure
        // and refresh once instead of exposing the raw JWT error in the chat.
        val jwtExpired = first.first in 400..403 && (
            error.contains("jwt expired") ||
                error.contains("token is expired") ||
                error.contains("invalid jwt") ||
                error.contains("expired token") ||
                (error.contains("\"exp\"") && error.contains("timestamp check failed"))
            )
        if (!jwtExpired) return first

        val context = appContext ?: return first
        synchronized(tokenRefreshLock) {
            // Another request may already have refreshed the token while this
            // request was waiting. Reuse it instead of rotating refresh tokens again.
            val newerToken = latestAccessToken
            if (!newerToken.isNullOrBlank() && newerToken != currentToken) {
                return requestOnce(method, path, newerToken, body, prefer)
            }
            // Refresh-token rotation is serialized in SessionStore so the foreground
            // UI and background service cannot invalidate each other's refresh token.
            val refreshed = SessionStore.refresh(context)
            val freshToken = refreshed.session?.accessToken
            if (!refreshed.success || freshToken.isNullOrBlank()) return first
            latestAccessToken = freshToken
            return requestOnce(method, path, freshToken, body, prefer)
        }
    }

    private fun requestOnce(
        method: String,
        path: String,
        accessToken: String,
        body: String?,
        prefer: String?
    ): Pair<Int, String> {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 15000
                readTimeout = 20000
                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                if (prefer != null) setRequestProperty("Prefer", prefer)
            }
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            return code to (stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            connection?.disconnect()
        }
    }

    private fun errorMessage(code: Int, raw: String): String {
        val json = runCatching { JSONObject(raw) }.getOrNull()
        return json?.optString("message")?.takeIf { it.isNotBlank() }
            ?: json?.optString("details")?.takeIf { it.isNotBlank() }
            ?: "Ошибка сервера ($code)."
    }

    fun createAvatarSignedUrl(accessToken: String, objectPath: String): ChatApiResult<String> {
        return try {
            val body = JSONObject().put("expiresIn", 3600).toString()
            val encodedPath = objectPath.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8") }
            val (code, raw) = request("POST", "/storage/v1/object/sign/avatars/$encodedPath", accessToken, body)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val signed = JSONObject(raw).optString("signedURL")
            if (signed.isBlank()) ChatApiResult(false, message = "Не удалось получить ссылку на фото.")
            else {
                val absolute = if (signed.startsWith("http")) signed
                    else BuildConfig.SUPABASE_URL.trimEnd('/') + "/storage/v1" + signed
                ChatApiResult(true, absolute)
            }
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось получить защищённую ссылку на фото.")
        }
    }

    fun uploadAvatar(accessToken: String, userId: String, bytes: ByteArray, mimeType: String): ChatApiResult<String> {
        return try {
            if (bytes.isEmpty() || bytes.size > 5 * 1024 * 1024) {
                return ChatApiResult(false, message = "Фото должно быть не больше 5 МБ.")
            }
            if (mimeType !in listOf("image/jpeg", "image/png", "image/webp")) {
                return ChatApiResult(false, message = "Поддерживаются JPG, PNG и WebP.")
            }
            val objectPath = "$userId/avatar." + when (mimeType) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                else -> "jpg"
            }
            val url = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/storage/v1/object/avatars/" + objectPath)
            val connection = (url.openConnection() as HttpURLConnection)
            try {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                connection.setRequestProperty("Authorization", "Bearer $accessToken")
                connection.setRequestProperty("Content-Type", mimeType)
                connection.setRequestProperty("x-upsert", "true")
                connection.outputStream.use { it.write(bytes) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
                else ChatApiResult(true, objectPath)
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить фото. Проверь интернет.")
        }
    }

    fun currentUser(accessToken: String): ChatApiResult<NexUser> {
        return try {
        val (code, raw) = request("GET", "/auth/v1/user", accessToken)
        if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
        val json = JSONObject(raw)
        ChatApiResult(true, NexUser(json.optString("id"), json.optString("email")))
    } catch (_: Exception) {
        ChatApiResult(false, message = "Не удалось получить профиль. Проверь интернет.")
        }
    }

    fun adminIsCurrentUser(accessToken: String): ChatApiResult<Boolean> {
        val (code, raw) = request("POST", "/rest/v1/rpc/admin_is_current_user", accessToken, "{}")
        if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
        return ChatApiResult(true, raw.trim().equals("true", ignoreCase = true))
    }

    fun adminPasswordIsSet(accessToken: String): ChatApiResult<Boolean> {
        val (code, raw) = request("POST", "/rest/v1/rpc/admin_password_is_set", accessToken, "{}")
        if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
        return ChatApiResult(true, raw.trim().equals("true", ignoreCase = true))
    }

    fun adminSetPassword(accessToken: String, newPassword: String, currentPassword: String? = null): ChatApiResult<Unit> {
        val body = JSONObject().put("p_new_password", newPassword)
            .put("p_current_password", currentPassword ?: JSONObject.NULL)
        val (code, raw) = request("POST", "/rest/v1/rpc/admin_set_password", accessToken, body.toString())
        return if (code in 200..299) ChatApiResult(true, Unit) else ChatApiResult(false, message = errorMessage(code, raw))
    }

    fun adminListProfiles(accessToken: String, adminPassword: String, search: String = ""): ChatApiResult<List<NexAdminProfile>> {
        val body = JSONObject().put("p_password", adminPassword).put("p_search", search).put("p_limit", 100)
        val (code, raw) = request("POST", "/rest/v1/rpc/admin_list_profiles", accessToken, body.toString())
        if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
        return try {
            val array = JSONArray(raw)
            val rows = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                NexAdminProfile(item.safeString("id"), item.safeString("username"), item.safeString("display_name"),
                    item.safeString("badge_type").takeIf { it.isNotBlank() },
                    item.safeString("badge_label").takeIf { it.isNotBlank() },
                    item.safeString("badge_platform").takeIf { it.isNotBlank() })
            }
            ChatApiResult(true, rows)
        } catch (_: Exception) { ChatApiResult(false, message = "Не удалось прочитать список пользователей.") }
    }

    fun adminSetProfileBadge(accessToken: String, adminPassword: String, userId: String,
        badgeType: String?, badgeLabel: String?, badgePlatform: String?): ChatApiResult<Unit> {
        val body = JSONObject().put("p_password", adminPassword).put("p_user_id", userId)
            .put("p_badge_type", badgeType ?: JSONObject.NULL)
            .put("p_badge_label", badgeLabel ?: JSONObject.NULL)
            .put("p_badge_platform", badgePlatform ?: JSONObject.NULL)
        val (code, raw) = request("POST", "/rest/v1/rpc/admin_set_profile_badge", accessToken, body.toString())
        return if (code in 200..299) ChatApiResult(true, Unit) else ChatApiResult(false, message = errorMessage(code, raw))
    }

    fun getMyProfile(accessToken: String, userId: String): ChatApiResult<NexProfile> {
        return try {
            val id = URLEncoder.encode(userId, "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/profiles?select=username,display_name,avatar_path,badge_type,badge_label,badge_platform&id=eq.$id&limit=1", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val item = JSONArray(raw).optJSONObject(0)
                ?: return ChatApiResult(false, message = "Профиль ещё не создан.")
            ChatApiResult(true, NexProfile(
                item.safeString("username"),
                item.safeString("display_name").ifBlank { item.safeString("username") },
                item.safeString("avatar_path").takeIf { it.isNotBlank() },
                item.safeString("badge_type").takeIf { it.isNotBlank() },
                item.safeString("badge_label").takeIf { it.isNotBlank() },
                item.safeString("badge_platform").takeIf { it.isNotBlank() }
            ))
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить профиль.")
        }
    }

    fun updateMyProfile(accessToken: String, userId: String, username: String, displayName: String, avatarPath: String?): ChatApiResult<NexProfile> {
        return try {
            val cleanUsername = username.trim()
            val cleanName = displayName.trim()
            if (!cleanUsername.matches(Regex("^[A-Za-z0-9_]{3,32}$"))) {
                return ChatApiResult(false, message = "Ник: 3–32 символа, только латинские буквы, цифры и _.")
            }
            if (cleanName.isBlank() || cleanName.length > 80) {
                return ChatApiResult(false, message = "Имя должно содержать от 1 до 80 символов.")
            }
            val id = URLEncoder.encode(userId, "UTF-8")
            val body = JSONObject().put("username", cleanUsername).put("display_name", cleanName).put("avatar_path", avatarPath).toString()
            val (code, raw) = request("PATCH", "/rest/v1/profiles?id=eq.$id", accessToken, body, "return=representation")
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val item = JSONArray(raw).optJSONObject(0)
                ?: return ChatApiResult(false, message = "Сервер не подтвердил сохранение профиля.")
            ChatApiResult(true, NexProfile(
                item.safeString("username"),
                item.safeString("display_name").ifBlank { item.safeString("username") },
                item.safeString("avatar_path").takeIf { it.isNotBlank() },
                item.safeString("badge_type").takeIf { it.isNotBlank() },
                item.safeString("badge_label").takeIf { it.isNotBlank() },
                item.safeString("badge_platform").takeIf { it.isNotBlank() }
            ))
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось сохранить профиль. Проверь интернет.")
        }
    }

    fun findUsers(accessToken: String, query: String): ChatApiResult<List<NexSearchUser>> {
        return try {
            val normalizedQuery = query.trim().removePrefix("@").trim()
            if (normalizedQuery.isBlank()) return ChatApiResult(true, emptyList())
            val safe = URLEncoder.encode(normalizedQuery, "UTF-8")
            val path = "/rest/v1/profiles?select=username,display_name,avatar_path,last_seen_at,badge_type,badge_label,badge_platform&or=(username.ilike.*$safe*,display_name.ilike.*$safe*)&limit=100"
            val (code, raw) = request("GET", path, accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val users = (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val username = item.safeString("username").takeIf { it.isNotBlank() && it.length <= 32 }
                    ?: return@mapNotNull null
                val displayName = item.safeString("display_name").ifBlank { username }
                val avatarPath = item.safeString("avatar_path").takeIf { it.isNotBlank() }
                val avatarUrl = avatarPath?.let { createAvatarSignedUrl(accessToken, it).value }
                NexSearchUser(username, displayName, avatarUrl, presenceIsOnline(item.safeString("last_seen_at")), item.safeString("badge_type").takeIf { it.isNotBlank() }, item.safeString("badge_label").takeIf { it.isNotBlank() }, item.safeString("badge_platform").takeIf { it.isNotBlank() })
            }
            ChatApiResult(true, users)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось выполнить поиск пользователей.")
        }
    }
    fun createDirectChat(accessToken: String, username: String): ChatApiResult<String> {
        return try {
        val normalizedUsername = username.trim().removePrefix("@").trim()
        if (normalizedUsername.isBlank()) return ChatApiResult(false, message = "Введи ник пользователя.")
        val body = JSONObject().put("p_username", normalizedUsername).toString()
        val (code, raw) = request("POST", "/rest/v1/rpc/create_direct_chat", accessToken, body)
        if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
        val id = runCatching { JSONArray(raw).optString(0) }.getOrNull()
            ?: raw.trim().trim('"')
        if (id.isBlank()) ChatApiResult(false, message = "Сервер не вернул идентификатор чата.")
        else ChatApiResult(true, id)
    } catch (_: Exception) {
        ChatApiResult(false, message = "Не удалось создать переписку.")
        }
    }
    fun createGroupChat(accessToken: String, title: String, usernames: List<String>): ChatApiResult<String> {
        return try {
            val names = JSONArray()
            usernames.map { it.trim().removePrefix("@") }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }.forEach { names.put(it) }
            val body = JSONObject().put("p_title", title.trim()).put("p_usernames", names).toString()
            val (code, raw) = request("POST", "/rest/v1/rpc/create_group_chat", accessToken, body)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val id = raw.trim().trim('"')
            if (id.isBlank()) ChatApiResult(false, message = "Сервер не вернул идентификатор группы.")
            else ChatApiResult(true, id)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось создать группу.")
        }
    }

    fun addGroupMember(accessToken: String, chatId: String, username: String): ChatApiResult<Boolean> {
        return try {
            val normalizedUsername = username.trim().trimStart('@').trim()
            if (normalizedUsername.isBlank()) return ChatApiResult(false, message = "Введи ник пользователя.")
            val body = JSONObject().put("p_chat_id", chatId).put("p_username", normalizedUsername).toString()
            val (code, raw) = request("POST", "/rest/v1/rpc/add_group_member", accessToken, body)
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось добавить участника.")
        }
    }

    fun listGroupMembers(accessToken: String, chatId: String): ChatApiResult<List<NexGroupMember>> {
        return try {
            val body = JSONObject().put("p_chat_id", chatId).toString()
            val (code, raw) = request("POST", "/rest/v1/rpc/list_group_members", accessToken, body)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val members = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                NexGroupMember(item.optString("user_id"), item.optString("username"), item.optString("display_name"), item.optString("role") == "admin")
            }
            ChatApiResult(true, members)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить участников группы.")
        }
    }

    fun listGroupTopics(accessToken: String, chatId: String): ChatApiResult<List<NexGroupTopic>> {
        return try {
            val id = URLEncoder.encode(chatId, "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/group_topics?select=id,chat_id,name,icon&chat_id=eq.$id&order=created_at.asc", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val rows = JSONArray(raw)
            ChatApiResult(true, (0 until rows.length()).mapNotNull { i ->
                rows.optJSONObject(i)?.let { NexGroupTopic(it.optString("id"), it.optString("chat_id"), it.optString("name"), it.optString("icon", "💬")) }
            })
        } catch (_: Exception) { ChatApiResult(false, message = "Не удалось загрузить темы группы.") }
    }

    fun createGroupTopic(accessToken: String, chatId: String, name: String, icon: String = "💬"): ChatApiResult<NexGroupTopic> {
        return try {
            val clean = name.trim()
            if (clean.length !in 1..64) return ChatApiResult(false, message = "Название темы должно содержать от 1 до 64 символов.")
            val payload = JSONObject().put("chat_id", chatId).put("name", clean).put("icon", icon).toString()
            val (code, raw) = request("POST", "/rest/v1/group_topics", accessToken, payload, "return=representation")
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val item = JSONArray(raw).optJSONObject(0) ?: return ChatApiResult(false, message = "Сервер не вернул созданную тему.")
            ChatApiResult(true, NexGroupTopic(item.optString("id"), item.optString("chat_id"), item.optString("name"), item.optString("icon", "💬")))
        } catch (_: Exception) { ChatApiResult(false, message = "Не удалось создать тему группы.") }
    }

    fun insertMessageMentions(accessToken: String, messageId: String, chatId: String, userIds: List<String>): ChatApiResult<Boolean> {
        return try {
            val ids = userIds.filter { it.isNotBlank() }.distinct().take(100)
            if (ids.isEmpty()) return ChatApiResult(true, true)
            val rows = JSONArray()
            ids.forEach { id -> rows.put(JSONObject().put("message_id", messageId).put("chat_id", chatId).put("mentioned_user_id", id)) }
            val (code, raw) = request("POST", "/rest/v1/message_mentions?on_conflict=message_id,mentioned_user_id", accessToken, rows.toString(), "resolution=ignore-duplicates,return=minimal")
            if (code in 200..299) ChatApiResult(true, true) else ChatApiResult(false, message = errorMessage(code, raw))
        } catch (_: Exception) { ChatApiResult(false, message = "Сообщение отправлено, но не удалось сохранить упоминания.") }
    }

    fun deleteGroupChat(accessToken: String, chatId: String): ChatApiResult<Boolean> {
        return try {
            val body = JSONObject().put("p_chat_id", chatId).toString()
            val (code, raw) = request("POST", "/rest/v1/rpc/delete_group_chat", accessToken, body)
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось удалить группу.")
        }
    }

    fun removeGroupMember(accessToken: String, chatId: String, userId: String): ChatApiResult<Boolean> {
        return try {
            val body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId).toString()
            val (code, raw) = request("POST", "/rest/v1/rpc/remove_group_member", accessToken, body)
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось удалить участника.")
        }
    }


    fun uploadChatMedia(
        accessToken: String, chatId: String, userId: String,
        input: java.io.InputStream, contentLength: Long,
        fileName: String, mimeType: String
    ): ChatApiResult<String> {
        return try {
            val tokenResult = accessTokenForStorageUpload(accessToken)
            val uploadToken = tokenResult.value
            if (!tokenResult.success || uploadToken.isNullOrBlank()) {
                return ChatApiResult(false, message = tokenResult.message)
            }
            if (contentLength > 50L * 1024 * 1024) {
                return ChatApiResult(false, message = "Файл должен быть размером не более 50 МБ.")
            }
            val allowed = mimeType.startsWith("image/") || mimeType.startsWith("audio/") ||
                mimeType.startsWith("video/") || mimeType in listOf(
                "application/octet-stream", "application/pdf", "text/plain", "text/csv",
                "application/zip", "application/x-7z-compressed", "application/x-rar-compressed",
                "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            )
            if (!allowed) return ChatApiResult(false, message = "Этот тип файла пока не поддерживается.")
            val safeName = fileName.substringAfterLast('/')
                .replace(Regex("[^A-Za-z0-9._-]"), "_").take(90).ifBlank { "attachment" }
            val objectPath = "$chatId/$userId/${UUID.randomUUID()}-$safeName"
            // Use the project's canonical Supabase URL, matching the REST and signed-URL
            // endpoints used elsewhere in the app.
            val url = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/storage/v1/object/chat-media/" +
                objectPath.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8") })
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.connectTimeout = 15000
                connection.readTimeout = 120000
                connection.setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                connection.setRequestProperty("Authorization", "Bearer $uploadToken")
                connection.setRequestProperty("Content-Type", mimeType)
                connection.setRequestProperty("x-upsert", "false")
                if (contentLength > 0) connection.setFixedLengthStreamingMode(contentLength)
                else connection.setChunkedStreamingMode(256 * 1024)
                input.use { source ->
                    connection.outputStream.use { target ->
                        val buffer = ByteArray(256 * 1024)
                        var copied = 0L
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            copied += count
                            if (copied > 50L * 1024 * 1024 || (contentLength > 0 && copied > contentLength)) {
                                throw IllegalArgumentException("Размер файла превышает допустимый предел.")
                            }
                            target.write(buffer, 0, count)
                        }
                        if (contentLength > 0 && copied != contentLength) {
                            throw java.io.IOException("Файл прочитан не полностью.")
                        }
                    }
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
                else ChatApiResult(true, objectPath)
            } finally {
                connection.disconnect()
            }
        } catch (error: Exception) {
            ChatApiResult(false, message = error.message?.takeIf { it.isNotBlank() }
                ?: "Не удалось загрузить файл. Проверь подключение.")
        }
    }

    fun createChatMediaSignedUrl(accessToken: String, objectPath: String): ChatApiResult<String> {
        return try {
            val encoded = objectPath.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8") }
            val (code, raw) = request("POST", "/storage/v1/object/sign/chat-media/$encoded", accessToken,
                JSONObject().put("expiresIn", 3600).toString())
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else {
                val signed = JSONObject(raw).optString("signedURL").trim()
                val base = BuildConfig.SUPABASE_URL.trimEnd('/')
                val absolute = when {
                    signed.startsWith("https://") -> signed
                    signed.startsWith("http://") -> ""
                    signed.startsWith("/storage/v1/") -> base + signed
                    signed.startsWith("/") -> base + "/storage/v1" + signed
                    signed.isNotBlank() -> base + "/storage/v1/" + signed
                    else -> ""
                }
                if (absolute.isBlank()) {
                    ChatApiResult(false, message = "Сервер вернул некорректную защищённую ссылку на файл.")
                } else {
                    ChatApiResult(true, absolute)
                }
            }
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось получить защищённую ссылку на файл.")
        }
    }

    fun downloadChatMediaForPlayback(context: Context, signedUrl: String, messageId: String, mimeType: String?, fileName: String?): ChatApiResult<java.io.File> {
        var output: java.io.File? = null
        return try {
            require(signedUrl.startsWith("https://")) { "Небезопасная ссылка на аудио." }
            val safeId = messageId.replace(Regex("[^A-Za-z0-9_-]"), "_")
            val cacheDir = java.io.File(context.cacheDir, "voice-playback").apply { mkdirs() }
            val mime = mimeType.orEmpty().substringBefore(";").trim().lowercase(Locale.ROOT)
            val sourceName = fileName.orEmpty().lowercase(Locale.ROOT)
            val extension = when {
                mime == "audio/webm" || mime.contains("webm") || sourceName.endsWith(".webm") -> "webm"
                mime == "audio/ogg" || mime.contains("ogg") || sourceName.endsWith(".ogg") || sourceName.endsWith(".opus") -> "ogg"
                mime == "audio/mpeg" || mime == "audio/mp3" || sourceName.endsWith(".mp3") -> "mp3"
                mime == "audio/wav" || mime == "audio/x-wav" || sourceName.endsWith(".wav") -> "wav"
                mime == "audio/3gpp" || sourceName.endsWith(".3gp") -> "3gp"
                else -> "m4a"
            }
            output = java.io.File(cacheDir, "$safeId.$extension")
            output!!.delete()
            val connection = (URL(signedUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 120000
                instanceFollowRedirects = true
                requestMethod = "GET"
            }
            try {
                if (connection.responseCode !in 200..299) {
                    throw java.io.IOException("Не удалось загрузить голосовое сообщение (HTTP ${connection.responseCode}).")
                }
                val responseMime = connection.contentType.orEmpty().substringBefore(";").trim().lowercase(Locale.ROOT)
                if (responseMime.contains("text/html") || responseMime.contains("application/json")) {
                    throw java.io.IOException("Сервер вернул не аудиофайл. Проверь доступ к вложению.")
                }
                val length = connection.contentLengthLong
                if (length > 50L * 1024L * 1024L) throw java.io.IOException("Голосовое сообщение больше 50 МБ.")
                connection.inputStream.use { input ->
                    java.io.FileOutputStream(output!!).use { target ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 50L * 1024L * 1024L) throw java.io.IOException("Голосовое сообщение больше 50 МБ.")
                            target.write(buffer, 0, count)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            if (output!!.length() <= 0L) throw java.io.IOException("Сервер вернул пустое аудио.")
            ChatApiResult(true, output)
        } catch (error: Exception) {
            output?.delete()
            ChatApiResult(false, message = error.message?.takeIf { it.isNotBlank() } ?: "Не удалось загрузить аудио.")
        }
    }

    private fun loadHiddenMessageIds(accessToken: String): Set<String> {
        val (code, raw) = request("GET", "/rest/v1/message_hidden_for_users?select=message_id", accessToken)
        if (code !in 200..299) return emptySet()
        val rows = JSONArray(raw)
        return (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("message_id")?.takeIf(String::isNotBlank) }.toSet()
    }

    fun hideMessagesForMe(accessToken: String, userId: String, messageIds: List<String>): ChatApiResult<Boolean> {
        return try {
            val ids = messageIds.map(String::trim).filter(String::isNotBlank).distinct().take(100)
            if (userId.isBlank() || ids.isEmpty()) return ChatApiResult(false, message = "Выбери сообщения для скрытия.")
            val rows = JSONArray()
            ids.forEach { id -> rows.put(JSONObject().put("user_id", userId).put("message_id", id)) }
            val (code, raw) = request(
                "POST",
                "/rest/v1/message_hidden_for_users?on_conflict=user_id,message_id",
                accessToken,
                rows.toString(),
                "resolution=merge-duplicates,return=minimal"
            )
            if (code in 200..299) ChatApiResult(true, true) else ChatApiResult(false, message = errorMessage(code, raw))
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось скрыть выбранные сообщения.")
        }
    }

    fun deleteMessage(accessToken: String, chatId: String, message: NexMessage): ChatApiResult<Boolean> {
        return try {
            val id = URLEncoder.encode(message.id, "UTF-8")
            val chat = URLEncoder.encode(chatId, "UTF-8")
            val (code, raw) = request(
                "DELETE",
                "/rest/v1/messages?id=eq.$id&chat_id=eq.$chat",
                accessToken,
                prefer = "return=representation"
            )
            if (code !in 200..299) {
                ChatApiResult(false, message = errorMessage(code, raw))
            } else {
                // Storage cleanup is best-effort; the message row deletion is authoritative.
                val objectPath = message.attachmentPath
                if (!objectPath.isNullOrBlank()) {
                    runCatching {
                        val encoded = objectPath.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8") }
                        request("DELETE", "/storage/v1/object/chat-media/$encoded", accessToken)
                    }
                }
                ChatApiResult(true, true)
            }
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось удалить сообщение. Проверь подключение.")
        }
    }

    fun sendAttachment(
        accessToken: String, chatId: String, senderId: String, path: String,
        fileName: String, mimeType: String, size: Long
    ): ChatApiResult<NexMessage> {
        return try {
            val type = when {
                mimeType.startsWith("image/") -> "image"
                mimeType.startsWith("video/") -> "video"
                mimeType.startsWith("audio/") -> "audio"
                else -> "file"
            }
            val body = JSONObject()
                .put("chat_id", chatId).put("sender_id", senderId)
                .put("body", fileName).put("message_type", type)
                .put("attachment_path", path).put("attachment_name", fileName)
                .put("attachment_mime", mimeType).put("attachment_size", size)
                .toString()
            val (code, raw) = request("POST", "/rest/v1/messages", accessToken, body, "return=representation")
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val item = JSONArray(raw).optJSONObject(0)
                ?: return ChatApiResult(false, message = "Сервер не подтвердил отправку файла.")
            val sent = NexMessage(
                item.optString("id"), item.optString("chat_id"), item.optString("sender_id"),
                item.optString("body"), item.optString("created_at"), item.optString("message_type"),
                item.optString("attachment_path").takeIf { it.isNotBlank() && it != "null" },
                item.optString("attachment_name").takeIf { it.isNotBlank() && it != "null" },
                item.optString("attachment_mime").takeIf { it.isNotBlank() && it != "null" },
                item.optLong("attachment_size").takeIf { it > 0 },
                item.optString("edited_at").takeIf { it.isNotBlank() && it != "null" },
                item.optString("reply_to_message_id").takeIf { it.isNotBlank() && it != "null" },
                item.optString("forwarded_from_message_id").takeIf { it.isNotBlank() && it != "null" }
            )
            runCatching { request("POST", "/push/notify", accessToken, JSONObject().put("messageId", sent.id).toString()) }
            ChatApiResult(true, sent)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось отправить вложение.")
        }
    }

    fun listChats(accessToken: String, userId: String): ChatApiResult<List<NexChat>> {
        return try {
        val uid = URLEncoder.encode(userId, "UTF-8")
        val path = "/rest/v1/chat_members?select=chat_id,chats(id,title,is_group,created_at,last_message_at)&user_id=eq.$uid&order=chats(last_message_at).desc.nullslast,chats(created_at).desc"
        val (code, raw) = request("GET", path, accessToken)
        if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
        val array = JSONArray(raw)
        val chats = (0 until array.length()).mapNotNull { index ->
            val chat = array.optJSONObject(index)?.optJSONObject("chats") ?: return@mapNotNull null
            val chatId = chat.optString("id")
            if (chatId.isBlank()) return@mapNotNull null
            NexChat(
                id = chatId,
                title = chat.safeString("title").ifBlank {
                    if (chat.optBoolean("is_group")) "Группа" else "Личная переписка"
                },
                isGroup = chat.optBoolean("is_group"),
                updatedAt = chat.safeString("last_message_at").ifBlank { chat.safeString("created_at") }
            )
        }.distinctBy { it.id }.sortedByDescending { it.updatedAt }
        // Load per-user archive/folder preferences. RLS limits rows to this user.
        val (preferencesCode, preferencesRaw) = request(
            "GET",
            "/rest/v1/chat_preferences?select=chat_id,is_archived,folder_name,notifications_enabled&user_id=eq.$uid",
            accessToken
        )
        val preferences = if (preferencesCode in 200..299) {
            val rows = JSONArray(preferencesRaw)
            (0 until rows.length()).mapNotNull { index ->
                val item = rows.optJSONObject(index) ?: return@mapNotNull null
                val chatId = item.safeString("chat_id")
                if (chatId.isBlank()) null else chatId to Triple(
                    item.optBoolean("is_archived"),
                    item.safeString("folder_name").takeIf { it.isNotBlank() && it != "null" },
                    if (item.has("notifications_enabled")) item.optBoolean("notifications_enabled") else true
                )
            }.toMap()
        } else emptyMap()
        val organizedChats = chats.map { chat ->
            val preference = preferences[chat.id]
            chat.copy(isArchived = preference?.first ?: false, folderName = preference?.second, notificationsEnabled = preference?.third ?: true)
        }
        // Resolve private avatars for direct-chat peers in two batched queries.
        val chatIds = organizedChats.filterNot { it.isGroup }.map { it.id }.distinct()
        if (chatIds.isEmpty()) return ChatApiResult(true, organizedChats)
        val idsParam = chatIds.joinToString(",") { it }
        val (membersCode, membersRaw) = request(
            "GET", "/rest/v1/chat_members?select=chat_id,user_id&chat_id=in.($idsParam)&user_id=neq.$uid", accessToken
        )
        if (membersCode !in 200..299) return ChatApiResult(true, organizedChats)
        val members = JSONArray(membersRaw)
        val peerByChat = (0 until members.length()).mapNotNull { i ->
            val item = members.optJSONObject(i) ?: return@mapNotNull null
            val chatId = item.optString("chat_id")
            val peerId = item.optString("user_id")
            if (chatId.isBlank() || peerId.isBlank()) null else chatId to peerId
        }.toMap()
        val peerIds = peerByChat.values.distinct()
        if (peerIds.isEmpty()) return ChatApiResult(true, chats)
        val peerParam = peerIds.joinToString(",") { it }
        val (profilesCode, profilesRaw) = request(
            "GET", "/rest/v1/profiles?select=id,username,display_name,avatar_path,last_seen_at&id=in.($peerParam)", accessToken
        )
        if (profilesCode !in 200..299) return ChatApiResult(true, chats)
        val profiles = JSONArray(profilesRaw)
        val avatarByUser = (0 until profiles.length()).mapNotNull { i ->
            val item = profiles.optJSONObject(i) ?: return@mapNotNull null
            val peerId = item.safeString("id")
            val path = item.safeString("avatar_path").takeIf { it.isNotBlank() }
            if (peerId.isBlank()) return@mapNotNull null
            val signedUrl = path?.let { createAvatarSignedUrl(accessToken, it).value }
            peerId to (signedUrl ?: "")
        }.toMap()
        val profileByUser = (0 until profiles.length()).mapNotNull { i ->
            val item = profiles.optJSONObject(i) ?: return@mapNotNull null
            val peerId = item.safeString("id")
            if (peerId.isBlank()) null else peerId to item.safeString("display_name")
                .ifBlank { item.safeString("username") }
        }.toMap()
        val lastSeenByUser = (0 until profiles.length()).mapNotNull { i ->
            val item = profiles.optJSONObject(i) ?: return@mapNotNull null
            val peerId = item.safeString("id")
            if (peerId.isBlank()) null else peerId to item.safeString("last_seen_at")
        }.toMap()
        val withAvatars = organizedChats.map { chat ->
            val peerId = peerByChat[chat.id]
            val resolvedTitle = if (!chat.isGroup && peerId != null) {
                profileByUser[peerId]?.takeIf { it.isNotBlank() } ?: chat.title
            } else chat.title
            chat.copy(
                title = resolvedTitle.takeUnless { it.equals("null", ignoreCase = true) }
                    ?.ifBlank { if (chat.isGroup) "Группа" else "Личная переписка" }
                    ?: if (chat.isGroup) "Группа" else "Личная переписка",
                avatarUrl = peerId?.let { avatarByUser[it]?.takeIf(String::isNotBlank) },
                peerUserId = peerId,
                isOnline = peerId?.let { presenceIsOnline(lastSeenByUser[it]) } ?: false
            )
        }
        ChatApiResult(true, withAvatars)
    } catch (_: Exception) {
        ChatApiResult(false, message = "Не удалось загрузить список чатов.")
        }
    }
    fun saveChatOrganization(accessToken: String, userId: String, chatId: String, isArchived: Boolean, folderName: String?): ChatApiResult<Boolean> {
        return try {
            val cleanFolder = folderName?.trim()?.takeIf { it.isNotEmpty() }
            if (userId.isBlank() || chatId.isBlank() || (cleanFolder != null && (cleanFolder.length > 32 || cleanFolder.any { it.isISOControl() }))) {
                return ChatApiResult(false, message = "Название папки должно содержать от 1 до 32 обычных символов.")
            }
            val payload = JSONObject().put("user_id", userId).put("chat_id", chatId)
                .put("is_archived", isArchived).put("folder_name", cleanFolder ?: JSONObject.NULL).toString()
            val (code, raw) = request("POST", "/rest/v1/chat_preferences?on_conflict=user_id,chat_id", accessToken,
                payload, "resolution=merge-duplicates,return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw)) else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось сохранить папку или архив чата.")
        }
    }

    fun saveChatNotifications(accessToken: String, userId: String, chatId: String, enabled: Boolean): ChatApiResult<Boolean> {
        return try {
            if (userId.isBlank() || chatId.isBlank()) {
                return ChatApiResult(false, message = "Не удалось определить чат или пользователя.")
            }
            val payload = JSONObject()
                .put("user_id", userId)
                .put("chat_id", chatId)
                .put("notifications_enabled", enabled)
                .toString()
            val (code, raw) = request(
                "POST",
                "/rest/v1/chat_preferences?on_conflict=user_id,chat_id",
                accessToken,
                payload,
                "resolution=merge-duplicates,return=minimal"
            )
            if (code in 200..299) ChatApiResult(true, true)
            else ChatApiResult(false, message = errorMessage(code, raw))
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось сохранить настройки уведомлений.")
        }
    }

    fun loadNewMessages(accessToken: String, chatId: String, after: NexMessage): ChatApiResult<List<NexMessage>> {
        return try {
            val id = URLEncoder.encode(chatId, "UTF-8")
            val timestamp = after.createdAt
            val messageId = after.id
            val expression = "or=(created_at.gt.$timestamp,and(created_at.eq.$timestamp,id.gt.$messageId))"
            val filter = URLEncoder.encode(expression.substringAfter("="), "UTF-8")
            val path = "/rest/v1/messages?select=id,chat_id,sender_id,body,created_at,message_type,attachment_path,attachment_name,attachment_mime,attachment_size,edited_at,reply_to_message_id,forwarded_from_message_id,silent,topic_id&chat_id=eq.$id&or=$filter&order=created_at.asc,id.asc&limit=100"
            val (code, raw) = request("GET", path, accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val rows = (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                NexMessage(
                    item.optString("id"), item.optString("chat_id"), item.optString("sender_id"),
                    item.optString("body"), item.optString("created_at"), item.optString("message_type", "text"),
                    item.optString("attachment_path").takeIf { it.isNotBlank() && it != "null" },
                    item.optString("attachment_name").takeIf { it.isNotBlank() && it != "null" },
                    item.optString("attachment_mime").takeIf { it.isNotBlank() && it != "null" },
                    item.optLong("attachment_size").takeIf { it > 0 },
                    topicId = item.optString("topic_id").takeIf { it.isNotBlank() && it != "null" }
                )
            }
            ChatApiResult(true, rows)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось проверить новые сообщения.")
        }
    }

    fun loadMessages(accessToken: String, chatId: String, offset: Int = 0, beforeMessage: NexMessage? = null): ChatApiResult<List<NexMessage>> {
        return try {
        val id = URLEncoder.encode(chatId, "UTF-8")
        // Для старых страниц используем курсор по дате и ID: новые сообщения не сдвигают границу выборки.
        val safeOffset = offset.coerceAtLeast(0)
        val cursorFilter = beforeMessage?.let { message ->
            val timestamp = message.createdAt
            val messageId = message.id
            val expression = "or=(created_at.lt.$timestamp,and(created_at.eq.$timestamp,id.lt.$messageId))"
            "&" + URLEncoder.encode(expression.substringBefore("="), "UTF-8") + "=" + URLEncoder.encode(expression.substringAfter("="), "UTF-8")
        }.orEmpty()
        val offsetFilter = if (beforeMessage == null) "&offset=$safeOffset" else ""
        val path = "/rest/v1/messages?select=id,chat_id,sender_id,body,created_at,message_type,attachment_path,attachment_name,attachment_mime,attachment_size,edited_at,reply_to_message_id,forwarded_from_message_id,silent,topic_id&chat_id=eq.$id$cursorFilter&order=created_at.desc,id.desc&limit=100$offsetFilter"
        val (code, raw) = request("GET", path, accessToken)
        if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
        val array = JSONArray(raw)
        val hiddenIds = loadHiddenMessageIds(accessToken)
        val messages = (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            NexMessage(
                item.optString("id"), item.optString("chat_id"),
                item.optString("sender_id"), item.optString("body"),
                item.optString("created_at"), item.optString("message_type", "text"),
                item.optString("attachment_path").takeIf { it.isNotBlank() && it != "null" },
                item.optString("attachment_name").takeIf { it.isNotBlank() && it != "null" },
                item.optString("attachment_mime").takeIf { it.isNotBlank() && it != "null" },
                item.optLong("attachment_size").takeIf { it > 0 },
                silent = item.optBoolean("silent", false),
                topicId = item.optString("topic_id").takeIf { it.isNotBlank() && it != "null" }
            )
        }
        ChatApiResult(true, messages.filterNot { it.id in hiddenIds }.reversed())
    } catch (_: Exception) {
        ChatApiResult(false, message = "Не удалось загрузить сообщения.")
        }
    }
    fun searchMessages(accessToken: String, chatId: String, query: String): ChatApiResult<List<NexMessage>> {
        return try {
            val clean = query.trim()
            if (clean.length < 2) return ChatApiResult(false, message = "Введите минимум 2 символа для поиска.")
            if (clean.length > 120 || chatId.isBlank()) return ChatApiResult(false, message = "Некорректный запрос поиска.")
            // Escape PostgREST/SQL LIKE metacharacters so the user's text is treated literally.
            val literal = clean.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_").replace("*", "\\*")
            val filter = URLEncoder.encode("ilike.*$literal*", "UTF-8")
            val id = URLEncoder.encode(chatId, "UTF-8")
            val select = "select=id,chat_id,sender_id,body,created_at,message_type,attachment_path,attachment_name,attachment_mime,attachment_size,edited_at,reply_to_message_id,forwarded_from_message_id"
            val base = "/rest/v1/messages?$select&chat_id=eq.$id"
            val bodyPath = "$base&body=$filter&order=created_at.desc,id.desc&limit=100"
            val fileFilter = URLEncoder.encode("ilike.*$literal*", "UTF-8")
            val filePath = "$base&attachment_name=$fileFilter&order=created_at.desc,id.desc&limit=100"
            val (bodyCode, bodyRaw) = request("GET", bodyPath, accessToken)
            if (bodyCode !in 200..299) return ChatApiResult(false, message = errorMessage(bodyCode, bodyRaw))
            val (fileCode, fileRaw) = request("GET", filePath, accessToken)
            if (fileCode !in 200..299) return ChatApiResult(false, message = errorMessage(fileCode, fileRaw))
            val combined = linkedMapOf<String, NexMessage>()
            fun appendRows(raw: String) {
                val array = JSONArray(raw)
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val message = NexMessage(
                        item.optString("id"), item.optString("chat_id"), item.optString("sender_id"),
                        item.optString("body"), item.optString("created_at"), item.optString("message_type", "text"),
                        item.optString("attachment_path").takeIf { it.isNotBlank() && it != "null" },
                        item.optString("attachment_name").takeIf { it.isNotBlank() && it != "null" },
                        item.optString("attachment_mime").takeIf { it.isNotBlank() && it != "null" },
                        item.optLong("attachment_size").takeIf { it > 0 },
                        item.optString("edited_at").takeIf { it.isNotBlank() && it != "null" },
                        item.optString("reply_to_message_id").takeIf { it.isNotBlank() && it != "null" },
                        item.optString("forwarded_from_message_id").takeIf { it.isNotBlank() && it != "null" }
                    )
                    if (message.id.isNotBlank()) combined[message.id] = message
                }
            }
            appendRows(bodyRaw)
            appendRows(fileRaw)
            val hiddenIds = loadHiddenMessageIds(accessToken)
            ChatApiResult(true, combined.values.filterNot { it.id in hiddenIds }.sortedBy { it.createdAt }.takeLast(100))
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось выполнить поиск сообщений и файлов.")
        }
    }

    fun searchHashtag(accessToken: String, chatId: String, rawTag: String): ChatApiResult<List<NexMessage>> {
        return try {
            val tag = rawTag.trim().removePrefix("#").lowercase()
            if (!tag.matches(Regex("[a-z0-9_]{1,64}"))) {
                return ChatApiResult(false, message = "Введите хештег в формате #название.")
            }
            val chat = URLEncoder.encode(chatId, "UTF-8")
            val encodedTag = URLEncoder.encode(tag, "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/message_hashtags?select=message_id&chat_id=eq.$chat&tag=eq.$encodedTag&order=created_at.desc&limit=100", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val ids = JSONArray(raw).let { rows -> (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("message_id")?.takeIf(String::isNotBlank) }.toSet() }
            if (ids.isEmpty()) return ChatApiResult(true, emptyList())
            val found = searchMessages(accessToken, chatId, "#$tag")
            if (!found.success) return found
            ChatApiResult(true, found.value.orEmpty().filter { it.id in ids })
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось выполнить поиск по хештегу.")
        }
    }

    fun markMessagesRead(accessToken: String, userId: String, messageIds: List<String>): ChatApiResult<Boolean> {
        return try {
            if (userId.isBlank()) return ChatApiResult(false, message = "Не удалось определить пользователя.")
            val ids = messageIds.filter { it.isNotBlank() }.distinct()
            if (ids.isEmpty()) return ChatApiResult(true, true)
            val rows = JSONArray()
            ids.forEach { id ->
                rows.put(JSONObject().put("message_id", id).put("user_id", userId))
            }
            val (code, raw) = request(
                "POST",
                "/rest/v1/message_receipts?on_conflict=message_id,user_id",
                accessToken,
                rows.toString(),
                "resolution=ignore-duplicates,return=minimal"
            )
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось отметить сообщения прочитанными.")
        }
    }

    fun loadMessageReceipts(accessToken: String, messageIds: List<String>): ChatApiResult<List<NexMessageReceipt>> {
        return try {
            val ids = messageIds.filter { it.isNotBlank() }.distinct()
            if (ids.isEmpty()) return ChatApiResult(true, emptyList())
            val filter = URLEncoder.encode("in.(" + ids.joinToString(",") + ")", "UTF-8")
            val (code, raw) = request(
                "GET",
                "/rest/v1/message_receipts?select=message_id,user_id,read_at&message_id=$filter",
                accessToken
            )
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val rawRows = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                Triple(item.safeString("message_id"), item.safeString("user_id"), item.safeString("read_at"))
            }.filter { it.first.isNotBlank() && it.second.isNotBlank() && it.third.isNotBlank() }
            val userIds = rawRows.map { it.second }.distinct()
            val names = if (userIds.isEmpty()) emptyMap() else {
                val userFilter = URLEncoder.encode("in.(" + userIds.joinToString(",") + ")", "UTF-8")
                val (profileCode, profileRaw) = request(
                    "GET",
                    "/rest/v1/profiles?select=id,username,display_name&id=$userFilter",
                    accessToken
                )
                if (profileCode in 200..299) {
                    val profileArray = JSONArray(profileRaw)
                    (0 until profileArray.length()).mapNotNull { i ->
                        val item = profileArray.optJSONObject(i) ?: return@mapNotNull null
                        val id = item.safeString("id")
                        val name = item.safeString("display_name").ifBlank { item.safeString("username") }
                        if (id.isBlank()) null else id to name.ifBlank { "Участник" }
                    }.toMap()
                } else emptyMap()
            }
            ChatApiResult(true, rawRows.map { (messageId, userId, readAt) ->
                NexMessageReceipt(messageId, userId, readAt, names[userId] ?: "Участник")
            })
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить отметки прочтения.")
        }
    }

    fun sendMessage(accessToken: String, chatId: String, senderId: String, message: String, replyToMessageId: String? = null, silent: Boolean = false, topicId: String? = null, notifyPush: Boolean = true): ChatApiResult<NexMessage> {
        return try {
        val cleanMessage = message.trim()
        if (cleanMessage.isEmpty()) {
            return ChatApiResult(false, message = "Нельзя отправить пустое сообщение.")
        }
        if (cleanMessage.length > 10000) {
            return ChatApiResult(false, message = "Сообщение слишком длинное. Максимум — 10000 символов.")
        }
        if (chatId.isBlank() || senderId.isBlank()) {
            return ChatApiResult(false, message = "Не удалось определить чат или отправителя.")
        }
        val body = JSONObject()
            .put("chat_id", chatId)
            .put("sender_id", senderId)
            .put("body", cleanMessage)
            .put("message_type", "text")
            .put("silent", silent)
        if (!replyToMessageId.isNullOrBlank()) body.put("reply_to_message_id", replyToMessageId)
        if (!topicId.isNullOrBlank()) body.put("topic_id", topicId)
        val (code, raw) = request("POST", "/rest/v1/messages", accessToken, body.toString(), "return=representation")
        if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
        val item = JSONArray(raw).optJSONObject(0)
            ?: return ChatApiResult(false, message = "Сервер не вернул отправленное сообщение.")
        val sent = NexMessage(
            item.optString("id"), item.optString("chat_id"),
            item.optString("sender_id"), item.optString("body"),
            item.optString("created_at"),
            silent = item.optBoolean("silent", false),
            topicId = item.optString("topic_id").takeIf { it.isNotBlank() && it != "null" }
        )
        // Push delivery is best-effort: a missing provider must never block sending a chat message.
        if (notifyPush) runCatching {
            request("POST", "/push/notify", accessToken,
                JSONObject().put("messageId", sent.id).toString())
        }
        ChatApiResult(true, sent)
    } catch (_: Exception) {
        ChatApiResult(false, message = "Не удалось отправить сообщение. Проверь интернет.")
        }
    }


    fun notifyMessageMentions(accessToken: String, messageId: String, mentionOnly: Boolean = true): ChatApiResult<Boolean> {
        return try {
            val payload = JSONObject().put("messageId", messageId).put("mentionOnly", mentionOnly).toString()
            val (code, raw) = request("POST", "/push/notify", accessToken, payload)
            if (code in 200..299) ChatApiResult(true, true)
            else ChatApiResult(false, message = errorMessage(code, raw))
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось отправить уведомления об упоминании.")
        }
    }

    fun createPoll(accessToken: String, chatId: String, senderId: String, question: String, options: List<String>): ChatApiResult<NexMessage> {
        return try {
            val cleanQuestion = question.trim()
            val cleanOptions = options.map { it.trim() }
            if (cleanQuestion.length !in 2..300 || cleanOptions.size !in 2..10 ||
                cleanOptions.any { it.length !in 1..120 } || cleanOptions.distinctBy { it.lowercase() }.size != cleanOptions.size) {
                return ChatApiResult(false, message = "Укажи вопрос и от 2 до 10 разных вариантов (до 120 символов каждый).")
            }
            val pollBody = JSONObject().put("question", cleanQuestion).put("options", JSONArray(cleanOptions)).toString()
            val payload = JSONObject().put("chat_id", chatId).put("sender_id", senderId)
                .put("body", pollBody).put("message_type", "poll").toString()
            val (code, raw) = request("POST", "/rest/v1/messages", accessToken, payload, "return=representation")
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val item = JSONArray(raw).optJSONObject(0)
                ?: return ChatApiResult(false, message = "Сервер не вернул созданный опрос.")
            val sent = NexMessage(item.optString("id"), item.optString("chat_id"),
                item.optString("sender_id"), item.optString("body"), item.optString("created_at"), "poll")
            runCatching { request("POST", "/push/notify", accessToken, JSONObject().put("messageId", sent.id).toString()) }
            ChatApiResult(true, sent)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось создать опрос.")
        }
    }

    fun loadPollVotes(accessToken: String, pollMessageIds: List<String>): ChatApiResult<List<NexPollVote>> {
        return try {
            val ids = pollMessageIds.distinct().filter { it.isNotBlank() }
            if (ids.isEmpty()) return ChatApiResult(true, emptyList())
            val filter = URLEncoder.encode("in.(" + ids.joinToString(",") + ")", "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/poll_votes?select=poll_message_id,user_id,option_index&poll_message_id=$filter", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val rows = JSONArray(raw)
            ChatApiResult(true, (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                NexPollVote(row.optString("poll_message_id"), row.optString("user_id"), row.optInt("option_index"))
            })
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить результаты опроса.")
        }
    }

    fun castPollVote(accessToken: String, pollMessageId: String, userId: String, optionIndex: Int): ChatApiResult<Boolean> {
        return try {
            if (pollMessageId.isBlank() || userId.isBlank() || optionIndex !in 0..9) {
                return ChatApiResult(false, message = "Некорректный вариант ответа.")
            }
            val payload = JSONObject().put("poll_message_id", pollMessageId)
                .put("user_id", userId).put("option_index", optionIndex).toString()
            val (code, raw) = request("POST", "/rest/v1/poll_votes?on_conflict=poll_message_id,user_id", accessToken,
                payload, "resolution=merge-duplicates,return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw)) else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось сохранить голос.")
        }
    }

    fun editMessage(accessToken: String, chatId: String, messageId: String, body: String): ChatApiResult<Boolean> {
        return try {
            val clean = body.trim()
            if (clean.isEmpty() || clean.length > 10000) return ChatApiResult(false, message = "Текст должен содержать от 1 до 10000 символов.")
            val chat = URLEncoder.encode(chatId, "UTF-8")
            val id = URLEncoder.encode(messageId, "UTF-8")
            val payload = JSONObject().put("body", clean).toString()
            val (code, raw) = request("PATCH", "/rest/v1/messages?id=eq.$id&chat_id=eq.$chat", accessToken, payload, "return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw)) else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось изменить сообщение.")
        }
    }

    fun forwardMessage(accessToken: String, targetChatId: String, senderId: String, source: NexMessage): ChatApiResult<Boolean> {
        return try {
            if (targetChatId.isBlank() || senderId.isBlank() || source.id.isBlank() ||
                source.chatId.isBlank() || targetChatId == source.chatId) {
                return ChatApiResult(false, message = "Выбери другой чат для пересылки.")
            }
            var copiedPath: String? = null
            var forwardToken = accessToken
            if (source.attachmentPath != null) {
                val sourceSegments = source.attachmentPath.split("/")
                if (sourceSegments.size != 3 || sourceSegments[0] != source.chatId ||
                    sourceSegments[1] != source.senderId ||
                    sourceSegments.any { it.isBlank() || it == "." || it == ".." }) {
                    return ChatApiResult(false, message = "Путь вложения не соответствует исходному сообщению.")
                }
                val tokenResult = accessTokenForStorageUpload(accessToken)
                val token = tokenResult.value
                if (!tokenResult.success || token.isNullOrBlank()) {
                    return ChatApiResult(false, message = tokenResult.message)
                }
                forwardToken = token
                val safeName = (source.attachmentName ?: "attachment")
                    .substringAfterLast('/')
                    .replace(Regex("[^A-Za-z0-9._-]"), "_").take(90).ifBlank { "attachment" }
                val destination = "$targetChatId/$senderId/${UUID.randomUUID()}-$safeName"
                val copyUrl = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/storage/v1/object/copy")
                val connection = copyUrl.openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.connectTimeout = 15000
                    connection.readTimeout = 60000
                    connection.setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setRequestProperty("Content-Type", "application/json")
                    val copyPayload = JSONObject().put("bucketId", "chat-media")
                        .put("sourceKey", source.attachmentPath)
                        .put("destinationKey", destination).toString()
                    connection.outputStream.use { it.write(copyPayload.toByteArray(Charsets.UTF_8)) }
                    val copyCode = connection.responseCode
                    val copyStream = if (copyCode in 200..299) connection.inputStream else connection.errorStream
                    val copyRaw = copyStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (copyCode !in 200..299) {
                        return ChatApiResult(false, message = errorMessage(copyCode, copyRaw))
                    }
                    copiedPath = destination
                } finally {
                    connection.disconnect()
                }
            }
            val payload = JSONObject()
                .put("chat_id", targetChatId)
                .put("sender_id", senderId)
                .put("body", source.body)
                .put("message_type", source.messageType)
                .put("attachment_path", copiedPath ?: JSONObject.NULL)
                .put("attachment_name", source.attachmentName ?: JSONObject.NULL)
                .put("attachment_mime", source.attachmentMime ?: JSONObject.NULL)
                .put("attachment_size", source.attachmentSize ?: JSONObject.NULL)
                .put("forwarded_from_message_id", source.id)
                .toString()
            val (code, raw) = request("POST", "/rest/v1/messages", forwardToken, payload, "return=minimal")
            if (code !in 200..299) {
                if (copiedPath != null) {
                    runCatching {
                        val cleanupUrl = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/storage/v1/object/chat-media/" +
                            copiedPath.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8") })
                        val cleanup = cleanupUrl.openConnection() as HttpURLConnection
                        try {
                            cleanup.requestMethod = "DELETE"
                            cleanup.connectTimeout = 10000
                            cleanup.readTimeout = 15000
                            cleanup.setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                            cleanup.setRequestProperty("Authorization", "Bearer $forwardToken")
                            cleanup.responseCode
                        } finally { cleanup.disconnect() }
                    }
                }
                ChatApiResult(false, message = errorMessage(code, raw))
            } else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось переслать сообщение или вложение.")
        }
    }

    fun pinMessage(accessToken: String, chatId: String, messageId: String, userId: String): ChatApiResult<Boolean> {
        return try {
            val payload = JSONObject().put("chat_id", chatId).put("message_id", messageId).put("pinned_by", userId).toString()
            val (code, raw) = request("POST", "/rest/v1/chat_pins?on_conflict=chat_id,message_id", accessToken, payload, "resolution=ignore-duplicates,return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw)) else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось закрепить сообщение.")
        }
    }

    fun unpinMessage(accessToken: String, chatId: String, messageId: String): ChatApiResult<Boolean> {
        return try {
            val chat = URLEncoder.encode(chatId, "UTF-8")
            val id = URLEncoder.encode(messageId, "UTF-8")
            val (code, raw) = request("DELETE", "/rest/v1/chat_pins?chat_id=eq.$chat&message_id=eq.$id", accessToken, prefer = "return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw)) else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось открепить сообщение.")
        }
    }

    fun saveMessage(accessToken: String, messageId: String, userId: String): ChatApiResult<Boolean> {
        return try {
            val payload = JSONObject().put("message_id", messageId).put("user_id", userId).toString()
            val (code, raw) = request("POST", "/rest/v1/saved_messages?on_conflict=user_id,message_id", accessToken, payload, "resolution=ignore-duplicates,return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw)) else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось сохранить сообщение.")
        }
    }

    fun removeSavedMessage(accessToken: String, messageId: String, userId: String): ChatApiResult<Boolean> {
        return try {
            val id = URLEncoder.encode(messageId, "UTF-8")
            val user = URLEncoder.encode(userId, "UTF-8")
            val (code, raw) = request("DELETE", "/rest/v1/saved_messages?message_id=eq.$id&user_id=eq.$user", accessToken, prefer = "return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw)) else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось удалить сохранённое сообщение.")
        }
    }

    fun saveChatDraft(accessToken: String, chatId: String, userId: String, draft: String): ChatApiResult<Boolean> {
        return try {
            if (draft.length > 10000) return ChatApiResult(false, message = "Черновик слишком длинный.")
            val payload = JSONObject().put("chat_id", chatId).put("user_id", userId)
                .put("body", draft).put("updated_at", Instant.now().toString()).toString()
            val (code, raw) = request("POST", "/rest/v1/chat_drafts?on_conflict=chat_id,user_id", accessToken, payload, "resolution=merge-duplicates,return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw)) else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось сохранить черновик.")
        }
    }

    fun loadChatDraft(accessToken: String, chatId: String, userId: String): ChatApiResult<String> {
        return try {
            val chat = URLEncoder.encode(chatId, "UTF-8")
            val user = URLEncoder.encode(userId, "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/chat_drafts?select=body&chat_id=eq.$chat&user_id=eq.$user&limit=1", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val value = JSONArray(raw).optJSONObject(0)?.optString("body").orEmpty()
            ChatApiResult(true, value)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить черновик.")
        }
    }

    fun deleteChatDraft(accessToken: String, chatId: String, userId: String): ChatApiResult<Boolean> {
        return try {
            val chat = URLEncoder.encode(chatId, "UTF-8")
            val user = URLEncoder.encode(userId, "UTF-8")
            val (code, raw) = request("DELETE", "/rest/v1/chat_drafts?chat_id=eq.$chat&user_id=eq.$user", accessToken, prefer = "return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw)) else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось удалить черновик.")
        }
    }

    fun loadCommunities(accessToken: String): ChatApiResult<List<NexCommunity>> {
        return try {
            val (code, raw) = request("GET", "/rest/v1/communities?select=id,owner_id,name,description,visibility,created_at&order=created_at.desc&limit=100", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val rows = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                NexCommunity(item.optString("id"), item.optString("owner_id"), item.optString("name"),
                    item.optString("description"), item.optString("visibility"), item.optString("created_at"))
            }
            ChatApiResult(true, rows)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить сообщества.")
        }
    }

    fun loadCommunityMemberships(accessToken: String, userId: String): ChatApiResult<Map<String, String>> {
        return try {
            val user = URLEncoder.encode(userId, "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/community_members?select=community_id,role&user_id=eq.$user", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val memberships = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                item.optString("community_id").takeIf { it.isNotBlank() }?.let { it to item.optString("role") }
            }.toMap()
            ChatApiResult(true, memberships)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить список участий.")
        }
    }

    fun createCommunity(
        accessToken: String, ownerId: String, name: String, description: String, visibility: String = "public"
    ): ChatApiResult<String> {
        return try {
            val body = JSONObject().put("owner_id", ownerId).put("name", name.trim())
                .put("description", description.trim()).put("visibility", if (visibility == "private") "private" else "public").toString()
            val (code, raw) = request("POST", "/rest/v1/communities", accessToken, body, "return=representation")
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val communityId = JSONArray(raw).optJSONObject(0)?.optString("id").orEmpty()
            if (communityId.isBlank()) return ChatApiResult(false, message = "Сервер не вернул ID сообщества.")
            val memberBody = JSONObject().put("community_id", communityId).put("user_id", ownerId).put("role", "owner").toString()
            val (memberCode, memberRaw) = request("POST", "/rest/v1/community_members", accessToken, memberBody)
            if (memberCode !in 200..299) return ChatApiResult(false, message = "Сообщество создано, но не удалось добавить владельца: " + errorMessage(memberCode, memberRaw))
            val channelBody = JSONObject().put("community_id", communityId).put("name", "общий")
                .put("description", "Главный канал сообщества").put("created_by", ownerId).toString()
            val (channelCode, channelRaw) = request("POST", "/rest/v1/community_channels", accessToken, channelBody)
            if (channelCode !in 200..299) return ChatApiResult(false, message = "Сообщество создано, но не удалось создать первый канал: " + errorMessage(channelCode, channelRaw))
            ChatApiResult(true, communityId)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось создать сообщество. Проверь подключение.")
        }
    }

    fun joinCommunity(accessToken: String, communityId: String, userId: String): ChatApiResult<Boolean> {
        return try {
            val body = JSONObject().put("community_id", communityId).put("user_id", userId).put("role", "member").toString()
            val (code, raw) = request("POST", "/rest/v1/community_members?on_conflict=community_id,user_id", accessToken,
                body, "resolution=ignore-duplicates,return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось вступить в сообщество.")
        }
    }

    fun setCommunityVisibility(
        accessToken: String, communityId: String, visibility: String
    ): ChatApiResult<Boolean> {
        return try {
            if (visibility !in listOf("public", "private")) return ChatApiResult(false, message = "Недопустимый тип сообщества.")
            val id = URLEncoder.encode(communityId, "UTF-8")
            val body = JSONObject().put("visibility", visibility).toString()
            val (code, raw) = request("PATCH", "/rest/v1/communities?id=eq.$id", accessToken, body, "return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось изменить приватность сообщества.")
        }
    }

    fun createCommunityInvite(accessToken: String, communityId: String): ChatApiResult<String> {
        return try {
            val body = JSONObject().put("p_community_id", communityId)
                .put("p_valid_hours", 8760).put("p_max_uses", 500).toString()
            val (code, raw) = request("POST", "/rest/v1/rpc/create_community_invite", accessToken, body)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val token = raw.trim().removeSurrounding("\"")
            if (token.isBlank()) ChatApiResult(false, message = "Сервер не вернул код приглашения.")
            else ChatApiResult(true, token)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось создать приглашение.")
        }
    }

    fun redeemCommunityInvite(accessToken: String, token: String): ChatApiResult<String> {
        return try {
            val body = JSONObject().put("p_token", token.trim()).toString()
            val (code, raw) = request("POST", "/rest/v1/rpc/redeem_community_invite", accessToken, body)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val communityId = raw.trim().removeSurrounding("\"")
            if (communityId.isBlank()) ChatApiResult(false, message = "Приглашение не вернуло сообщество.")
            else ChatApiResult(true, communityId)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось применить приглашение.")
        }
    }

    fun loadCommunityMembers(accessToken: String, communityId: String): ChatApiResult<List<NexCommunityMember>> {
        return try {
            val id = URLEncoder.encode(communityId, "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/community_members?select=community_id,user_id,role,joined_at&community_id=eq.$id&order=created_at.asc", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val rows = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                NexCommunityMember(item.optString("community_id"), item.optString("user_id"),
                    item.optString("role"), item.optString("joined_at"))
            }
            ChatApiResult(true, rows)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить участников сообщества.")
        }
    }

    fun updateCommunityMemberRole(
        accessToken: String, communityId: String, memberId: String, role: String
    ): ChatApiResult<Boolean> {
        return try {
            if (role !in listOf("admin", "member")) return ChatApiResult(false, message = "Недопустимая роль.")
            val community = URLEncoder.encode(communityId, "UTF-8")
            val member = URLEncoder.encode(memberId, "UTF-8")
            val body = JSONObject().put("role", role).toString()
            val (code, raw) = request("PATCH",
                "/rest/v1/community_members?community_id=eq.$community&user_id=eq.$member",
                accessToken, body, "return=minimal")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось изменить роль участника.")
        }
    }

    fun removeCommunityMember(
        accessToken: String, communityId: String, memberId: String
    ): ChatApiResult<Boolean> {
        return try {
            val community = URLEncoder.encode(communityId, "UTF-8")
            val member = URLEncoder.encode(memberId, "UTF-8")
            val (code, raw) = request("DELETE",
                "/rest/v1/community_members?community_id=eq.$community&user_id=eq.$member",
                accessToken)
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось удалить участника.")
        }
    }

    fun loadCommunityChannels(accessToken: String, communityId: String): ChatApiResult<List<NexCommunityChannel>> {
        return try {
            val id = URLEncoder.encode(communityId, "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/community_channels?select=id,community_id,name,description,is_announcement,created_by,created_at&community_id=eq.$id&order=joined_at.asc", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val rows = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                NexCommunityChannel(item.optString("id"), item.optString("community_id"), item.optString("name"),
                    item.optString("description"), item.optBoolean("is_announcement"), item.optString("created_by"), item.optString("created_at"))
            }
            ChatApiResult(true, rows)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить каналы.")
        }
    }

    fun createCommunityChannel(
        accessToken: String, communityId: String, creatorId: String, name: String, description: String
    ): ChatApiResult<Boolean> {
        return try {
            val body = JSONObject().put("community_id", communityId).put("created_by", creatorId)
                .put("name", name.trim()).put("description", description.trim()).toString()
            val (code, raw) = request("POST", "/rest/v1/community_channels", accessToken, body)
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось создать канал.")
        }
    }

    fun loadCommunityMessages(accessToken: String, channelId: String): ChatApiResult<List<NexCommunityMessage>> {
        return try {
            val id = URLEncoder.encode(channelId, "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/community_messages?select=id,channel_id,sender_id,body,created_at&channel_id=eq.$id&order=created_at.asc&limit=200", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val rows = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                NexCommunityMessage(item.optString("id"), item.optString("channel_id"), item.optString("sender_id"),
                    item.optString("body"), item.optString("created_at"))
            }
            ChatApiResult(true, rows)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить сообщения канала.")
        }
    }

    fun sendCommunityMessage(
        accessToken: String, channelId: String, senderId: String, message: String
    ): ChatApiResult<Boolean> {
        return try {
            val body = JSONObject().put("channel_id", channelId).put("sender_id", senderId)
                .put("body", message.trim()).toString()
            val (code, raw) = request("POST", "/rest/v1/community_messages", accessToken, body)
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось отправить сообщение в канал.")
        }
    }

    fun saveCallHistoryStart(
        accessToken: String, callId: String, chatId: String, callerId: String,
        calleeId: String, mediaType: String
    ): ChatApiResult<Boolean> {
        return try {
            val body = JSONObject().put("call_id", callId).put("chat_id", chatId)
                .put("caller_id", callerId).put("callee_id", calleeId)
                .put("media_type", mediaType).put("status", "ringing").toString()
            val (code, raw) = request(
                "POST", "/rest/v1/call_history?on_conflict=call_id", accessToken,
                body, "resolution=merge-duplicates,return=minimal"
            )
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось сохранить запись о звонке.")
        }
    }

    fun finishCallHistory(
        accessToken: String, callId: String, status: String, durationSeconds: Long
    ): ChatApiResult<Boolean> {
        return try {
            val id = URLEncoder.encode(callId, "UTF-8")
            val body = JSONObject().put("status", status)
                .put("ended_at", Instant.now().toString())
                .put("duration_seconds", durationSeconds.coerceAtLeast(0)).toString()
            val (code, raw) = request("PATCH", "/rest/v1/call_history?call_id=eq.$id", accessToken, body)
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось обновить историю звонков.")
        }
    }

    fun updateCallHistoryStatus(accessToken: String, callId: String, status: String): ChatApiResult<Boolean> {
        return try {
            val id = URLEncoder.encode(callId, "UTF-8")
            val body = JSONObject().put("status", status).toString()
            val (code, raw) = request("PATCH", "/rest/v1/call_history?call_id=eq.$id", accessToken, body)
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось обновить состояние звонка.")
        }
    }

    fun loadCallHistory(accessToken: String, userId: String, chatId: String? = null): ChatApiResult<List<NexCallHistory>> {
        return try {
            val user = URLEncoder.encode(userId, "UTF-8")
            val filter = if (chatId.isNullOrBlank()) "or=(caller_id.eq.$user,callee_id.eq.$user)"
                else "chat_id=eq.${URLEncoder.encode(chatId, "UTF-8")}&or=(caller_id.eq.$user,callee_id.eq.$user)"
            val path = "/rest/v1/call_history?select=call_id,chat_id,caller_id,callee_id,media_type,status,started_at,ended_at,duration_seconds&$filter&order=started_at.desc&limit=100"
            val (code, raw) = request("GET", path, accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val rows = (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                NexCallHistory(
                    item.optString("call_id"), item.optString("chat_id"),
                    item.optString("caller_id"), item.optString("callee_id"),
                    item.optString("media_type"), item.optString("status"),
                    item.optString("started_at"), item.optString("ended_at").takeIf { it.isNotBlank() },
                    item.optLong("duration_seconds")
                )
            }
            ChatApiResult(true, rows)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить историю звонков.")
        }
    }

    fun findCallPeer(accessToken: String, chatId: String, currentUserId: String): ChatApiResult<String> {
        return try {
            val chat = URLEncoder.encode(chatId, "UTF-8")
            val user = URLEncoder.encode(currentUserId, "UTF-8")
            val path = "/rest/v1/chat_members?select=user_id&chat_id=eq.$chat&user_id=neq.$user&limit=1"
            val (code, raw) = request("GET", path, accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val peer = JSONArray(raw).optJSONObject(0)?.optString("user_id").orEmpty()
            if (peer.isBlank()) ChatApiResult(false, message = "В этом чате не найден собеседник для звонка.")
            else ChatApiResult(true, peer)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось определить собеседника.")
        }
    }

    fun createGroupCall(
        accessToken: String, callId: String, chatId: String, callerId: String,
        mediaType: String, participantIds: List<String>
    ): ChatApiResult<Boolean> {
        return try {
            require(mediaType == "audio" || mediaType == "video")
            val sessionBody = JSONObject()
                .put("call_id", callId).put("chat_id", chatId)
                .put("caller_id", callerId).put("media_type", mediaType)
                .put("status", "ringing").toString()
            val (sessionCode, sessionRaw) = request(
                "POST", "/rest/v1/group_call_sessions", accessToken,
                sessionBody, "return=minimal"
            )
            if (sessionCode !in 200..299) return ChatApiResult(false, message = errorMessage(sessionCode, sessionRaw))

            val uniqueIds = (participantIds + callerId).filter { it.isNotBlank() }.distinct()
            val rows = JSONArray()
            uniqueIds.forEach { id ->
                rows.put(JSONObject().put("call_id", callId).put("user_id", id)
                    .put("status", if (id == callerId) "joined" else "invited")
                    .apply { if (id == callerId) put("joined_at", Instant.now().toString()) })
            }
            val (participantCode, participantRaw) = request(
                "POST", "/rest/v1/group_call_participants", accessToken,
                rows.toString(), "resolution=merge-duplicates,return=minimal"
            )
            if (participantCode !in 200..299) {
                updateGroupCallSession(accessToken, callId, "failed", 0L)
                return ChatApiResult(false, message = errorMessage(participantCode, participantRaw))
            }
            ChatApiResult(true, true)
        } catch (e: Exception) {
            ChatApiResult(false, message = e.message ?: "Не удалось создать групповой звонок.")
        }
    }

    fun loadGroupCallParticipants(accessToken: String, callId: String): ChatApiResult<List<NexGroupCallParticipant>> {
        return try {
            val id = URLEncoder.encode(callId, "UTF-8")
            val path = "/rest/v1/group_call_participants?select=call_id,user_id,status,invited_at,joined_at,left_at&call_id=eq.$id&order=invited_at.asc"
            val (code, raw) = request("GET", path, accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val items = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                NexGroupCallParticipant(
                    item.optString("call_id"), item.optString("user_id"),
                    item.optString("status"), item.optString("invited_at"),
                    item.optString("joined_at").takeIf { it.isNotBlank() && it != "null" },
                    item.optString("left_at").takeIf { it.isNotBlank() && it != "null" }
                )
            }
            ChatApiResult(true, items)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось загрузить участников группового звонка.")
        }
    }

    fun updateGroupCallParticipant(
        accessToken: String, callId: String, userId: String, status: String
    ): ChatApiResult<Boolean> {
        return try {
            require(status in setOf("joined", "declined", "left", "missed"))
            val id = URLEncoder.encode(callId, "UTF-8")
            val user = URLEncoder.encode(userId, "UTF-8")
            val body = JSONObject().put("status", status)
                .put("joined_at", if (status == "joined") Instant.now().toString() else JSONObject.NULL)
                .put("left_at", if (status in setOf("left", "declined", "missed")) Instant.now().toString() else JSONObject.NULL)
                .toString()
            val (code, raw) = request(
                "PATCH", "/rest/v1/group_call_participants?call_id=eq.$id&user_id=eq.$user",
                accessToken, body
            )
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось обновить статус участника.")
        }
    }

    fun updateGroupCallSession(
        accessToken: String, callId: String, status: String, durationSeconds: Long
    ): ChatApiResult<Boolean> {
        return try {
            require(status in setOf("ongoing", "completed", "cancelled", "failed"))
            val id = URLEncoder.encode(callId, "UTF-8")
            val body = JSONObject().put("status", status)
                .put("duration_seconds", durationSeconds.coerceAtLeast(0))
                .apply {
                    if (status in setOf("completed", "cancelled", "failed")) {
                        put("ended_at", Instant.now().toString())
                    }
                }.toString()
            val (code, raw) = request(
                "PATCH", "/rest/v1/group_call_sessions?call_id=eq.$id", accessToken, body
            )
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else ChatApiResult(true, true)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось обновить состояние группового звонка.")
        }
    }

    fun findGroupCallPeers(accessToken: String, chatId: String, currentUserId: String): ChatApiResult<List<String>> {
        return try {
            val chat = URLEncoder.encode(chatId, "UTF-8")
            val user = URLEncoder.encode(currentUserId, "UTF-8")
            val path = "/rest/v1/chat_members?select=user_id&chat_id=eq.$chat&user_id=neq.$user&order=joined_at.asc"
            val (code, raw) = request("GET", path, accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val ids = (0 until array.length()).mapNotNull { i ->
                array.optJSONObject(i)?.optString("user_id")?.takeIf { it.isNotBlank() }
            }.distinct()
            ChatApiResult(true, ids)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось получить участников группы.")
        }
    }

    fun sendCallSignal(
        accessToken: String, callId: String, chatId: String,
        fromUserId: String, toUserId: String, signalType: String,
        payload: JSONObject = JSONObject()
    ): ChatApiResult<String> {
        return try {
            val body = JSONObject()
                .put("call_id", callId).put("chat_id", chatId)
                .put("from_user_id", fromUserId).put("to_user_id", toUserId)
                .put("signal_type", signalType).put("payload", payload)
                .toString()
            val (code, raw) = request("POST", "/rest/v1/call_signals", accessToken, body, "return=representation")
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else {
                val id = JSONArray(raw).optJSONObject(0)?.optString("id").orEmpty()
                if (id.isBlank()) ChatApiResult(false, message = "Сервер не подтвердил сигнал звонка.")
                else ChatApiResult(true, id)
            }
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось отправить сигнал звонка.")
        }
    }

    fun loadIncomingCallOffers(accessToken: String, userId: String): ChatApiResult<List<NexCallSignal>> {
        return try {
            val user = URLEncoder.encode(userId, "UTF-8")
            val since = URLEncoder.encode(Instant.now().minusSeconds(60).toString(), "UTF-8")
            val path = "/rest/v1/call_signals?select=id,call_id,chat_id,from_user_id,to_user_id,signal_type,payload,created_at&to_user_id=eq.$user&signal_type=in.(offer,group_invite)&created_at=gte.$since&order=created_at.desc&limit=10"
            val (code, raw) = request("GET", path, accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val signals = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                NexCallSignal(
                    item.optString("id"), item.optString("call_id"), item.optString("chat_id"),
                    item.optString("from_user_id"), item.optString("to_user_id"),
                    item.optString("signal_type"), item.optJSONObject("payload") ?: JSONObject(),
                    item.optString("created_at")
                )
            }
            val pendingSignals = signals.filter { signal ->
                if (signal.signalType != "group_invite") return@filter true
                val call = URLEncoder.encode(signal.callId, "UTF-8")
                val userIdEncoded = URLEncoder.encode(userId, "UTF-8")
                val participantPath = "/rest/v1/group_call_participants?select=status&call_id=eq.$call&user_id=eq.$userIdEncoded&limit=1"
                val (participantCode, participantRaw) = request("GET", participantPath, accessToken)
                if (participantCode !in 200..299) return@filter false
                val participant = JSONArray(participantRaw).optJSONObject(0)
                participant?.optString("status")?.let { it == "invited" || it == "ringing" } == true
            }
            ChatApiResult(true, pendingSignals)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось проверить входящие звонки.")
        }
    }

    fun loadCallSignals(accessToken: String, callId: String): ChatApiResult<List<NexCallSignal>> {
        return try {
            val id = URLEncoder.encode(callId, "UTF-8")
            val path = "/rest/v1/call_signals?select=id,call_id,chat_id,from_user_id,to_user_id,signal_type,payload,created_at&call_id=eq.$id&order=created_at.desc,id.desc&limit=500"
            val (code, raw) = request("GET", path, accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val signals = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                NexCallSignal(
                    item.optString("id"), item.optString("call_id"), item.optString("chat_id"),
                    item.optString("from_user_id"), item.optString("to_user_id"),
                    item.optString("signal_type"), item.optJSONObject("payload") ?: JSONObject(),
                    item.optString("created_at")
                )
            }.asReversed()
            ChatApiResult(true, signals)
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось получить сигналы звонка.")
        }
    }


    fun uploadStoryMedia(accessToken: String, userId: String, storyId: String, input: java.io.InputStream, mimeType: String, fileName: String): ChatApiResult<String> {
        return try {
            val bytes = input.use { it.readBytes() }
            if (bytes.isEmpty() || bytes.size > 50 * 1024 * 1024) return ChatApiResult(false, message = "Фото или видео должно быть не больше 50 МБ.")
            if (!(mimeType.startsWith("image/") || mimeType.startsWith("video/"))) return ChatApiResult(false, message = "Поддерживаются только фото и видео.")
            val tokenResult = accessTokenForStorageUpload(accessToken)
            val token = tokenResult.value
            if (!tokenResult.success || token.isNullOrBlank()) return ChatApiResult(false, message = tokenResult.message)
            val safeName = fileName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "story" }
            val path = "$userId/$storyId/${UUID.randomUUID()}-$safeName"
            val encoded = path.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8") }
            val connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/storage/v1/object/story-media/" + encoded).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; doOutput = true; connectTimeout = 15000; readTimeout = 120000
                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", mimeType)
                setRequestProperty("x-upsert", "false")
                setFixedLengthStreamingMode(bytes.size)
            }
            try {
                connection.outputStream.use { it.write(bytes) }
                val status = connection.responseCode
                if (status !in 200..299) ChatApiResult(false, message = errorMessage(status, connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()))
                else ChatApiResult(true, path)
            } finally { connection.disconnect() }
        } catch (e: Exception) { ChatApiResult(false, message = e.message ?: "Не удалось загрузить историю.") }
    }

    fun createStory(accessToken: String, storyId: String, userId: String, mediaPath: String, mimeType: String, caption: String, audience: String, selectedUserIds: List<String> = emptyList()): ChatApiResult<Boolean> {
        return try {
            if (audience !in listOf("everyone", "contacts", "close_friends", "selected", "contacts_except")) {
                return ChatApiResult(false, message = "Неизвестная аудитория истории.")
            }
            val selected = selectedUserIds.distinct().filter { it != userId }
            if (audience in listOf("selected", "contacts_except") && selected.isEmpty()) {
                return ChatApiResult(false, message = "Выбери пользователей для этой аудитории.")
            }
            val payload = JSONObject()
                .put("p_story_id", storyId)
                .put("p_media_path", mediaPath)
                .put("p_media_mime", mimeType)
                .put("p_caption", caption.take(500))
                .put("p_audience", audience)
                .put("p_selected_user_ids", JSONArray(selected))
                .put("p_expires_at", Instant.now().plusSeconds(86400).toString())
            val (code, raw) = request(
                "POST",
                "/rest/v1/rpc/create_story_with_audience",
                accessToken,
                payload.toString()
            )
            if (code !in 200..299) {
                val encodedPath = mediaPath.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8") }
                request("DELETE", "/storage/v1/object/story-media/$encodedPath", accessToken)
                return ChatApiResult(false, message = errorMessage(code, raw))
            }
            ChatApiResult(true, true)
        } catch (e: Exception) {
            ChatApiResult(false, message = e.message ?: "Не удалось опубликовать историю.")
        }
    }

    fun listStories(accessToken: String): ChatApiResult<List<NexStory>> {
        return try {
            val now = URLEncoder.encode(Instant.now().toString(), "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/stories?select=id,owner_id,media_path,media_mime,caption,audience,created_at,expires_at&expires_at=gt.$now&order=created_at.desc&limit=300", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            val items = (0 until array.length()).mapNotNull { i ->
                val x = array.optJSONObject(i) ?: return@mapNotNull null
                NexStory(x.optString("id"), x.optString("owner_id"), x.optString("media_path"), x.optString("media_mime"), x.optString("caption"), x.optString("audience"), x.optString("created_at"), x.optString("expires_at"))
            }
            ChatApiResult(true, items)
        } catch (e: Exception) { ChatApiResult(false, message = e.message ?: "Не удалось загрузить истории.") }
    }

    fun createStorySignedUrl(accessToken: String, path: String): ChatApiResult<String> {
        return try {
            val encoded = path.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8") }
            val (code, raw) = request("POST", "/storage/v1/object/sign/story-media/$encoded", accessToken, JSONObject().put("expiresIn", 900).toString())
            if (code !in 200..299) ChatApiResult(false, message = errorMessage(code, raw))
            else {
                val signed = JSONObject(raw).optString("signedURL")
                val absolute = if (signed.startsWith("http")) signed else BuildConfig.SUPABASE_URL.trimEnd('/') + "/storage/v1" + signed
                if (absolute.isBlank()) ChatApiResult(false, message = "Сервер не вернул ссылку на историю.") else ChatApiResult(true, absolute)
            }
        } catch (e: Exception) { ChatApiResult(false, message = e.message ?: "Не удалось открыть историю.") }
    }

    fun markStoryViewed(accessToken: String, storyId: String, viewerId: String): ChatApiResult<Boolean> {
        return try {
            val body = JSONObject().put("story_id", storyId).put("viewer_id", viewerId).put("viewed_at", Instant.now().toString()).toString()
            val (code, raw) = request("POST", "/rest/v1/story_views", accessToken, body, "resolution=merge-duplicates")
            if (code in 200..299) ChatApiResult(true, true) else ChatApiResult(false, message = errorMessage(code, raw))
        } catch (e: Exception) { ChatApiResult(false, message = "Не удалось отметить просмотр.") }
    }

    fun reactToStory(accessToken: String, storyId: String, userId: String, emoji: String): ChatApiResult<Boolean> {
        return try {
            val body = JSONObject().put("story_id", storyId).put("user_id", userId).put("emoji", emoji).toString()
            val (code, raw) = request("POST", "/rest/v1/story_reactions", accessToken, body, "resolution=ignore-duplicates")
            if (code in 200..299) ChatApiResult(true, true) else ChatApiResult(false, message = errorMessage(code, raw))
        } catch (e: Exception) { ChatApiResult(false, message = "Не удалось отправить реакцию.") }
    }

    fun deleteStory(accessToken: String, story: NexStory): ChatApiResult<Boolean> {
        return try {
            val id = URLEncoder.encode(story.id, "UTF-8")
            val (code, raw) = request("DELETE", "/rest/v1/stories?id=eq.$id", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val encoded = story.mediaPath.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8") }
            request("DELETE", "/storage/v1/object/story-media/$encoded", accessToken)
            ChatApiResult(true, true)
        } catch (e: Exception) { ChatApiResult(false, message = e.message ?: "Не удалось удалить историю.") }
    }


    fun listStoryCloseFriends(accessToken: String, ownerId: String): ChatApiResult<List<String>> {
        return try {
            val owner = URLEncoder.encode(ownerId, "UTF-8")
            val (code, raw) = request("GET", "/rest/v1/story_close_friends?select=friend_id&owner_id=eq.$owner", accessToken)
            if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            val array = JSONArray(raw)
            ChatApiResult(true, (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("friend_id")?.takeIf(String::isNotBlank) })
        } catch (e: Exception) { ChatApiResult(false, message = e.message ?: "Не удалось загрузить близких друзей.") }
    }

    fun replaceStoryCloseFriends(accessToken: String, ownerId: String, friendIds: List<String>): ChatApiResult<Boolean> {
        return try {
            val owner = URLEncoder.encode(ownerId, "UTF-8")
            val (deleteCode, deleteRaw) = request("DELETE", "/rest/v1/story_close_friends?owner_id=eq.$owner", accessToken)
            if (deleteCode !in 200..299) return ChatApiResult(false, message = errorMessage(deleteCode, deleteRaw))
            val ids = friendIds.distinct().filter { it.isNotBlank() && it != ownerId }
            if (ids.isNotEmpty()) {
                val rows = JSONArray()
                ids.forEach { rows.put(JSONObject().put("owner_id", ownerId).put("friend_id", it)) }
                val (code, raw) = request("POST", "/rest/v1/story_close_friends", accessToken, rows.toString())
                if (code !in 200..299) return ChatApiResult(false, message = errorMessage(code, raw))
            }
            ChatApiResult(true, true)
        } catch (e: Exception) { ChatApiResult(false, message = e.message ?: "Не удалось сохранить близких друзей.") }
    }

}
