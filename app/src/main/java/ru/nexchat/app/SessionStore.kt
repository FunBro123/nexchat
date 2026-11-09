package ru.nexchat.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Stores only the rotating Supabase refresh token and account email.
 * The access token is short-lived and is obtained again from Supabase on startup.
 */
object SessionStore {
    private const val FILE_NAME = "nexchat_secure_session"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_EMAIL = "email"

    fun read(context: Context): AuthSession? = runCatching {
        val prefs = preferences(context)
        val refreshToken = prefs.getString(KEY_REFRESH_TOKEN, null).orEmpty()
        val email = prefs.getString(KEY_EMAIL, null).orEmpty()
        if (refreshToken.isBlank()) null else AuthSession("", refreshToken, email)
    }.getOrNull()

    fun save(context: Context, session: AuthSession) {
        preferences(context).edit()
            .putString(KEY_REFRESH_TOKEN, session.refreshToken)
            .putString(KEY_EMAIL, session.email)
            .apply()
    }

    fun clear(context: Context) {
        runCatching { preferences(context).edit().clear().apply() }
    }

    private fun preferences(context: Context) = EncryptedSharedPreferences.create(
        context,
        FILE_NAME,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )
}
