package ru.nexchat.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AuthSession(val accessToken: String, val refreshToken: String, val email: String)
data class AuthCallResult(val success: Boolean, val message: String, val session: AuthSession? = null, val sessionExpired: Boolean = false)

object SupabaseAuth {
    private fun configError(): String? {
        if (BuildConfig.SUPABASE_URL.isBlank() || BuildConfig.SUPABASE_ANON_KEY.isBlank()) {
            return "Не настроены параметры Supabase в GitHub Actions."
        }
        if (!BuildConfig.SUPABASE_URL.startsWith("https://")) return "Неверный адрес Supabase."
        return null
    }

    fun signUp(email: String, password: String): AuthCallResult {
        configError()?.let { return AuthCallResult(false, it) }
        val normalizedEmail = email.trim().lowercase()
        val result = post("/auth/v1/signup", JSONObject().put("email", normalizedEmail).put("password", password))
        if (!result.success) return result
        return if (result.session != null) result.copy(message = "Аккаунт создан. Вход выполнен.")
        else AuthCallResult(true, "Аккаунт создан. Проверь почту и подтверди адрес, затем войди.")
    }

    fun signIn(email: String, password: String): AuthCallResult {
        configError()?.let { return AuthCallResult(false, it) }
        val normalizedEmail = email.trim().lowercase()
        return post("/auth/v1/token?grant_type=password", JSONObject().put("email", normalizedEmail).put("password", password))
    }

    fun refresh(refreshToken: String, email: String): AuthCallResult {
        configError()?.let { return AuthCallResult(false, it) }
        val result = post("/auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", refreshToken))
        return result.copy(
            session = result.session?.copy(email = email),
            sessionExpired = !result.success && result.sessionExpired
        )
    }

    fun signOut(accessToken: String) {
        configError()?.let { return }
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/auth/v1/logout?scope=local").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Accept", "application/json")
            }
            connection.responseCode
        } catch (_: Exception) {
            // Local credentials are cleared regardless; server revocation is best-effort.
        } finally {
            connection?.disconnect()
        }
    }


    fun signOutOtherSessions(accessToken: String): AuthCallResult {
        configError()?.let { return AuthCallResult(false, it) }
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/auth/v1/logout?scope=others").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Accept", "application/json")
            }
            val status = connection.responseCode
            if (status in 200..299) {
                AuthCallResult(true, "Остальные сеансы завершены.")
            } else {
                val detail = (if (status >= 400) connection.errorStream else connection.inputStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                AuthCallResult(false, if (status == 401) "Сессия истекла. Войди снова."
                    else if (status == 429) "Слишком много запросов. Попробуй позже."
                    else "Не удалось завершить другие сеансы (код $status).")
            }
        } catch (_: Exception) {
            AuthCallResult(false, "Не удалось связаться с сервером. Проверь интернет.")
        } finally {
            connection?.disconnect()
        }
    }

    private fun post(
        path: String,
        body: JSONObject,
        allowEmptySuccess: Boolean = false
    ): AuthCallResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrNull()
            if (status in 200..299) {
                if (json == null && !allowEmptySuccess) {
                    return AuthCallResult(false, "Некорректный ответ сервера.")
                }
                val access = json?.optString("access_token").orEmpty()
                val refresh = json?.optString("refresh_token").orEmpty()
                val email = json?.optJSONObject("user")?.optString("email").orEmpty()
                val session = if (access.isNotBlank() && refresh.isNotBlank()) AuthSession(access, refresh, email) else null
                AuthCallResult(true, "Запрос выполнен.", session)
            } else {
                val detail = json?.optString("msg")?.takeIf { it.isNotBlank() }
                    ?: json?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: json?.optString("error_description")?.takeIf { it.isNotBlank() }
                val message = when {
                    status == 400 && detail?.contains("Email not confirmed", true) == true -> "Сначала подтверди адрес по письму из почты."
                    status == 400 && detail?.contains("Invalid login credentials", true) == true -> "Неверная почта или пароль. Проверь адрес и раскладку клавиатуры. Если аккаунт ещё не создан — зарегистрируйся."
                    status == 400 || status == 422 -> detail ?: "Проверь почту, пароль и настройки Supabase."
                    status == 429 -> "Слишком много попыток. Подожди немного."
                    status in 500..599 -> "Сервис авторизации временно недоступен."
                    else -> detail ?: "Ошибка авторизации (код $status)."
                }
                AuthCallResult(false, message, sessionExpired = status == 400 && (detail?.contains("refresh", true) == true || detail?.contains("token", true) == true || detail?.contains("session", true) == true))
            }
        } catch (_: java.net.SocketTimeoutException) {
            AuthCallResult(false, "Сервер долго не отвечает. Проверь интернет.")
        } catch (_: Exception) {
            AuthCallResult(false, "Не удалось связаться с Supabase. Проверь интернет и настройки.")
        } finally {
            connection?.disconnect()
        }
    }
}
