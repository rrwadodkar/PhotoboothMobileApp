package com.photobooth.client.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photobooth.client.data.discovery.ServerDiscoveryManager
import com.photobooth.client.data.local.DiscoverySettingsStore
import com.photobooth.client.data.local.TokenStore
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AuthUiState(
    val serverUrl: String = TokenStore.DEFAULT_SERVER_URL,
    val tailscaleHostname: String = "",
    val tailscaleActive: Boolean = false,
    val isDiscovering: Boolean = false,
    val username: String = "",
    val email: String = "",
    val password: String = "",
    val isLoading: Boolean = false,
    val isTestingConnection: Boolean = false,
    val connectionMessage: String? = null,
    val errorMessage: String? = null,
    val infoMessage: String? = null
)

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val tokenStore: TokenStore,
    private val discoverySettingsStore: DiscoverySettingsStore,
    private val serverDiscoveryManager: ServerDiscoveryManager,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        AuthUiState(
            serverUrl = tokenStore.getServerBaseUrl(),
            tailscaleHostname = discoverySettingsStore.getSnapshot().tailscaleHostname,
            tailscaleActive = serverDiscoveryManager.isTailscaleActive()
        )
    )
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            serverDiscoveryManager.tailscaleActive.collect { active ->
                _uiState.update { it.copy(tailscaleActive = active) }
            }
        }
        viewModelScope.launch {
            discoverySettingsStore.settingsFlow.collect { settings ->
                _uiState.update { state ->
                    if (state.tailscaleHostname.isBlank() && settings.tailscaleHostname.isNotBlank()) {
                        state.copy(tailscaleHostname = settings.tailscaleHostname)
                    } else {
                        state
                    }
                }
            }
        }
        if (discoverySettingsStore.getSnapshot().autoDiscoveryEnabled) {
            runDiscovery(showFailureMessage = false)
        }
    }

    fun onServerUrlChanged(url: String) {
        _uiState.update { it.copy(serverUrl = url, connectionMessage = null, errorMessage = null) }
    }

    fun onTailscaleHostnameChanged(host: String) {
        _uiState.update { it.copy(tailscaleHostname = host, connectionMessage = null, errorMessage = null) }
    }

    fun onUsernameChanged(value: String) {
        _uiState.update { it.copy(username = value, errorMessage = null) }
    }

    fun onEmailChanged(value: String) {
        _uiState.update { it.copy(email = value, errorMessage = null) }
    }

    fun onPasswordChanged(value: String) {
        _uiState.update { it.copy(password = value, errorMessage = null) }
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, infoMessage = null, connectionMessage = null) }
    }

    fun discoverServer() {
        val currentSettings = discoverySettingsStore.getSnapshot()
        discoverySettingsStore.updateDiscoveryConfig(
            autoDiscoveryEnabled = currentSettings.autoDiscoveryEnabled,
            tailscaleHostname = _uiState.value.tailscaleHostname,
            serverPort = currentSettings.serverPort,
            tailscaleApiKey = currentSettings.tailscaleApiKey
        )
        runDiscovery(showFailureMessage = true)
    }

    private fun runDiscovery(showFailureMessage: Boolean) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDiscovering = true,
                    connectionMessage = null,
                    errorMessage = if (showFailureMessage) null else it.errorMessage
                )
            }
            serverDiscoveryManager.discoverBestServer(updateActiveUrl = true)
                .onSuccess { server ->
                    _uiState.update {
                        it.copy(
                            isDiscovering = false,
                            serverUrl = server.url,
                            tailscaleActive = serverDiscoveryManager.refreshTailscaleStatus(),
                            connectionMessage = "Discovered via ${server.source.label} (${server.healthStatus})"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isDiscovering = false,
                            tailscaleActive = serverDiscoveryManager.refreshTailscaleStatus(),
                            errorMessage = if (showFailureMessage) {
                                err.message ?: "No server discovered"
                            } else {
                                it.errorMessage
                            }
                        )
                    }
                }
        }
    }

    fun testConnection() {
        val url = _uiState.value.serverUrl
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingConnection = true, connectionMessage = null, errorMessage = null) }
            authRepository.testHealth(url)
                .onSuccess { status ->
                    _uiState.update {
                        it.copy(
                            isTestingConnection = false,
                            serverUrl = tokenStore.getServerBaseUrl(),
                            connectionMessage = "Connected (status: $status)"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isTestingConnection = false,
                            errorMessage = "Cannot reach server: ${errorParser.messageFrom(err)}"
                        )
                    }
                }
        }
    }

    fun login(onSuccess: () -> Unit) {
        val state = _uiState.value
        if (state.username.isBlank() || state.password.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Username and password are required") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            authRepository.login(state.serverUrl, state.username, state.password)
                .onSuccess {
                    _uiState.update { it.copy(isLoading = false, password = "") }
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = errorParser.messageFrom(err)
                        )
                    }
                }
        }
    }

    fun register(onRegistered: () -> Unit) {
        val state = _uiState.value
        when {
            state.username.trim().length < 3 -> {
                _uiState.update { it.copy(errorMessage = "Username must be at least 3 characters") }
                return
            }
            !state.email.contains("@") -> {
                _uiState.update { it.copy(errorMessage = "Enter a valid email address") }
                return
            }
            state.password.length < 8 -> {
                _uiState.update { it.copy(errorMessage = "Password must be at least 8 characters") }
                return
            }
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            authRepository.register(state.serverUrl, state.username, state.email, state.password)
                .onSuccess { msg ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            infoMessage = "$msg. You can now sign in."
                        )
                    }
                    onRegistered()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = errorParser.messageFrom(err)
                        )
                    }
                }
        }
    }
}
