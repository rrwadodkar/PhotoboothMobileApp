package com.photobooth.client.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.photobooth.client.data.discovery.EndpointType
import com.photobooth.client.data.discovery.TailscaleUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class DiscoverySettings(
    val autoDiscoveryEnabled: Boolean = true,
    val tailscaleHostname: String = "",
    val serverPort: Int = DEFAULT_PORT,
    val tailscaleApiKey: String = "",
    val lastLanUrl: String? = null,
    val lastTailscaleUrl: String? = null
) {
    companion object {
        const val DEFAULT_PORT = 3000
    }
}

@Singleton
class DiscoverySettingsStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs: SharedPreferences = createEncryptedPrefs(context)

    private val _settingsFlow = MutableStateFlow(loadSettings())
    val settingsFlow: StateFlow<DiscoverySettings> = _settingsFlow.asStateFlow()

    fun getSnapshot(): DiscoverySettings = _settingsFlow.value

    fun setAutoDiscoveryEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_DISCOVERY, enabled) }
        _settingsFlow.value = loadSettings()
    }

    fun updateDiscoveryConfig(
        autoDiscoveryEnabled: Boolean,
        tailscaleHostname: String,
        serverPort: Int,
        tailscaleApiKey: String
    ) {
        val sanitizedPort = serverPort.takeIf { it in 1..65535 } ?: DiscoverySettings.DEFAULT_PORT
        prefs.edit {
            putBoolean(KEY_AUTO_DISCOVERY, autoDiscoveryEnabled)
            putString(KEY_TAILSCALE_HOSTNAME, tailscaleHostname.trim())
            putInt(KEY_SERVER_PORT, sanitizedPort)
            putString(KEY_TAILSCALE_API_KEY, tailscaleApiKey.trim())
        }
        _settingsFlow.value = loadSettings()
    }

    /**
     * Remembers a verified Photobooth server URL by endpoint type so future network transitions
     * between Wi-Fi LAN and Tailscale can immediately re-probe known endpoints.
     */
    fun recordDiscoveredUrl(url: String) {
        val normalized = TokenStore.normalizeUrl(url)
        when (TailscaleUtils.classifyEndpoint(normalized)) {
            EndpointType.LAN -> prefs.edit { putString(KEY_LAST_LAN_URL, normalized) }
            EndpointType.TAILSCALE -> prefs.edit { putString(KEY_LAST_TAILSCALE_URL, normalized) }
            EndpointType.USB, EndpointType.EMULATOR, EndpointType.OTHER -> return
        }
        _settingsFlow.value = loadSettings()
    }

    private fun loadSettings(): DiscoverySettings {
        return DiscoverySettings(
            autoDiscoveryEnabled = prefs.getBoolean(KEY_AUTO_DISCOVERY, true),
            tailscaleHostname = prefs.getString(KEY_TAILSCALE_HOSTNAME, "") ?: "",
            serverPort = prefs.getInt(KEY_SERVER_PORT, DiscoverySettings.DEFAULT_PORT)
                .takeIf { it in 1..65535 } ?: DiscoverySettings.DEFAULT_PORT,
            tailscaleApiKey = prefs.getString(KEY_TAILSCALE_API_KEY, "") ?: "",
            lastLanUrl = prefs.getString(KEY_LAST_LAN_URL, null)?.takeIf { it.isNotBlank() },
            lastTailscaleUrl = prefs.getString(KEY_LAST_TAILSCALE_URL, null)?.takeIf { it.isNotBlank() }
        )
    }

    companion object {
        private const val PREFS_FILE = "photobooth_discovery_prefs"
        private const val KEY_AUTO_DISCOVERY = "auto_discovery_enabled"
        private const val KEY_TAILSCALE_HOSTNAME = "tailscale_hostname"
        private const val KEY_SERVER_PORT = "server_port"
        private const val KEY_TAILSCALE_API_KEY = "tailscale_api_key"
        private const val KEY_LAST_LAN_URL = "last_lan_url"
        private const val KEY_LAST_TAILSCALE_URL = "last_tailscale_url"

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
