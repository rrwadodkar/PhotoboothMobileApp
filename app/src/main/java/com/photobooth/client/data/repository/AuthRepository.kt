package com.photobooth.client.data.repository

import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.dto.LoginRequest
import com.photobooth.client.data.api.dto.RegisterRequest
import com.photobooth.client.data.discovery.ServerDiscoveryManager
import com.photobooth.client.data.local.DiscoverySettingsStore
import com.photobooth.client.data.local.TokenStore
import com.photobooth.client.worker.BackupScheduler
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepository @Inject constructor(
    private val apiService: ApiService,
    private val tokenStore: TokenStore,
    private val discoverySettingsStore: DiscoverySettingsStore,
    private val serverDiscoveryManager: ServerDiscoveryManager,
    private val backupScheduler: BackupScheduler,
    private val errorParser: ApiErrorParser
) {
    suspend fun testHealth(serverUrl: String): Result<String> {
        val normalized = tokenStore.setServerBaseUrl(serverUrl)
        return serverDiscoveryManager.verifyServerReachable(normalized)
    }

    suspend fun login(serverUrl: String, username: String, password: String): Result<Unit> = runCatching {
        val normalized = tokenStore.setServerBaseUrl(serverUrl)
        val response = apiService.login(
            LoginRequest(username = username.trim(), password = password)
        )
        if (!response.isSuccessful) {
            error(errorParser.messageFrom(response))
        }
        val body = response.body() ?: error("Empty login response")
        discoverySettingsStore.recordDiscoveredUrl(normalized)
        tokenStore.saveSession(
            token = body.token,
            mediaToken = body.mediaToken,
            username = username.trim()
        )
    }

    suspend fun register(
        serverUrl: String,
        username: String,
        email: String,
        password: String
    ): Result<String> = runCatching {
        val normalized = tokenStore.setServerBaseUrl(serverUrl)
        val response = apiService.register(
            RegisterRequest(
                username = username.trim(),
                email = email.trim(),
                password = password
            )
        )
        if (!response.isSuccessful) {
            error(errorParser.messageFrom(response))
        }
        discoverySettingsStore.recordDiscoveredUrl(normalized)
        response.body()?.message ?: "Account created"
    }

    suspend fun refreshMediaToken(): Result<String> = runCatching {
        val resp = apiService.refreshMediaToken()
        if (!resp.isSuccessful) {
            error(errorParser.messageFrom(resp))
        }
        val token = resp.body()?.mediaToken ?: error("Missing media_token")
        tokenStore.saveMediaToken(token)
        token
    }

    suspend fun logout() {
        runCatching { apiService.logout() }
        backupScheduler.cancelAll()
        tokenStore.clearSession()
    }
}
