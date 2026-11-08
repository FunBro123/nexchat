package ru.nexchat.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AuthCallResult(val success: Boolean, val message: String)

object SupabaseAuth {
    private fun configError(): String? {
        if (BuildConfig.SUPABASE_URL.isBlank() || BuildConfig.SUPABASE_ANON_KEY.isBlank()) {
            return "Сначала нужно указать SUPABASE_URL и SUPABASE_ANON_KEY в настройках сборки."
        }
        if (!BuildConfig.SUPABASE_URL.startsWith("https://")) return "Адрес Supabase должен начинаться с https://."
        return null
    }

    fun requestSmsCode(phone: String): AuthCallResult {
        configError()?.let { return AuthCallResult(false, it) }
        return post("/auth/v1/otp", JSONObject().put("phone", phone).put("create_user", true))
    }

    fun verifySmsCode(phone: String, code: String): AuthCallResult {
        configError()?.let { return AuthCallResult(false, it) }
        val result = post("/auth/v1/verify", JSONObject().put("type", "sms").put("phone", phone).put("token", code))
        return if (result.success) AuthCallResult(true, "Номер подтверждён. Вход выполнен.") else result
    }

    private fun post(path: String, body: JSONObject): AuthCallResult {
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
            if (status in 200..299) AuthCallResult(true, "Запрос успешно обработан.")
            else {
                val json = runCatching { JSONObject(raw) }.getOrNull()
                val detail = json?.optString("msg")?.takeIf { it.isNotBlank() }
                    ?: json?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: json?.optString("error_description")?.takeIf { it.isNotBlank() }
                val message = when (status) {
                    429 -> "Слишком много запросов. Подожди перед повторной попыткой."
                    400, 422 -> detail ?: "Проверь номер и настройки SMS в Supabase."
                    in 500..599 -> "Сервис авторизации временно недоступен."
                    else -> detail ?: "Не удалось выполнить запрос (код $status)."
                }
                AuthCallResult(false, message)
            }
        } catch (_: java.net.SocketTimeoutException) {
            AuthCallResult(false, "Сервер долго не отвечает. Проверь интернет и попробуй позже.")
        } catch (_: Exception) {
            AuthCallResult(false, "Не удалось связаться с Supabase. Проверь адрес проекта и интернет.")
        } finally {
            connection?.disconnect()
        }
    }
}
