package com.photobooth.client.data.local

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AuthEvent {
    data object Unauthorized : AuthEvent
}

interface SessionTokenProvider {
    fun getSessionToken(): String?
    fun getMediaToken(): String?
    fun getServerBaseUrl(): String
    fun saveMediaToken(mediaToken: String)
    fun clearSession()
    fun notifyUnauthorized()
    fun isMediaTokenExpiringSoon(bufferSeconds: Long = 120L): Boolean
}

@Singleton
class TokenStore @Inject constructor(
    @ApplicationContext context: Context
) : SessionTokenProvider {

    private val prefs: SharedPreferences = createEncryptedPrefs(context)

    private val _isLoggedIn = MutableStateFlow(!getSessionToken().isNullOrBlank())
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn.asStateFlow()

    private val _serverBaseUrl = MutableStateFlow(loadNormalizedServerUrl())
    val serverBaseUrl: StateFlow<String> = _serverBaseUrl.asStateFlow()

    private val _username = MutableStateFlow(prefs.getString(KEY_USERNAME, null))
    val username: StateFlow<String?> = _username.asStateFlow()

    private val _authEvents = MutableSharedFlow<AuthEvent>(extraBufferCapacity = 1)
    val authEvents: SharedFlow<AuthEvent> = _authEvents.asSharedFlow()

    override fun getSessionToken(): String? = prefs.getString(KEY_AUTH_TOKEN, null)

    override fun getMediaToken(): String? = prefs.getString(KEY_MEDIA_TOKEN, null)

    override fun getServerBaseUrl(): String = _serverBaseUrl.value

    fun setServerBaseUrl(rawUrl: String): String {
        val normalized = normalizeUrl(rawUrl)
        prefs.edit().putString(KEY_SERVER_URL, normalized).apply()
        _serverBaseUrl.value = normalized
        return normalized
    }

    fun saveSession(token: String, mediaToken: String, username: String) {
        prefs.edit()
            .putString(KEY_AUTH_TOKEN, token)
            .putString(KEY_MEDIA_TOKEN, mediaToken)
            .putString(KEY_USERNAME, username)
            .apply()
        _username.value = username
        _isLoggedIn.value = true
    }

    override fun saveMediaToken(mediaToken: String) {
        prefs.edit().putString(KEY_MEDIA_TOKEN, mediaToken).apply()
    }

    override fun clearSession() {
        prefs.edit()
            .remove(KEY_AUTH_TOKEN)
            .remove(KEY_MEDIA_TOKEN)
            .remove(KEY_USERNAME)
            .apply()
        _username.value = null
        _isLoggedIn.value = false
    }

    override fun notifyUnauthorized() {
        _authEvents.tryEmit(AuthEvent.Unauthorized)
    }

    override fun isMediaTokenExpiringSoon(bufferSeconds: Long): Boolean {
        val token = getMediaToken() ?: return true
        val expEpochSec = parseJwtExpirationSeconds(token) ?: return false
        val nowSec = System.currentTimeMillis() / 1000L
        return (expEpochSec - nowSec) <= bufferSeconds
    }

    private fun loadNormalizedServerUrl(): String {
        val stored = prefs.getString(KEY_SERVER_URL, null)
        return if (stored.isNullOrBlank()) DEFAULT_SERVER_URL else normalizeUrl(stored)
    }

    companion object {
        const val DEFAULT_SERVER_URL = "http://10.0.2.2:3000"
        private const val PREFS_FILE = "photobooth_secure_prefs"
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_MEDIA_TOKEN = "media_token"
        private const val KEY_SERVER_URL = "server_base_url"
        private const val KEY_USERNAME = "username"

        fun normalizeUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return DEFAULT_SERVER_URL
            return if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "http://$trimmed"
            }
        }

        internal fun parseJwtExpirationSeconds(jwt: String): Long? {
            return try {
                val parts = jwt.split(".")
                if (parts.size < 2) return null
                val payloadBytes = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                val json = JSONObject(String(payloadBytes, Charsets.UTF_8))
                if (json.has("exp")) json.getLong("exp") else null
            } catch (_: Exception) {
                null
            }
        }

        private fun createEncryptedPrefs(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
    }
}
