package com.photobooth.client.data.repository

import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.*
import com.photobooth.client.data.local.TokenStore
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MemorySettingsRepository @Inject constructor(
    private val apiService: ApiService,
    private val tokenStore: TokenStore,
    private val mediaUrlBuilder: MediaUrlBuilder
) {
    // --- Memories ---
    suspend fun listMemories(): Result<List<MemoryVideoDto>> = runCatching {
        apiService.listMemories()
    }

    suspend fun listSuggestions(): Result<List<MemorySuggestionDto>> = runCatching {
        apiService.listMemorySuggestions()
    }

    suspend fun createMemory(request: CreateMemoryRequest): Result<MemoryVideoDto> = runCatching {
        apiService.createMemory(request)
    }

    suspend fun autoGenerateMemories(): Result<List<MemoryVideoDto>> = runCatching {
        apiService.autoGenerateMemories()
    }

    suspend fun deleteMemory(memoryId: String): Result<Unit> = runCatching {
        apiService.deleteMemory(memoryId)
        Unit
    }

    suspend fun prepareMemoryStreamUrl(memoryId: String): Result<String> = runCatching {
        if (tokenStore.getMediaToken().isNullOrBlank() || tokenStore.isMediaTokenExpiringSoon()) {
            val resp = apiService.refreshMediaToken()
            if (resp.isSuccessful) {
                resp.body()?.mediaToken?.let { tokenStore.saveMediaToken(it) }
            }
        }
        mediaUrlBuilder.memoryVideoUrl(memoryId)
    }

    // --- Scan & Settings ---
    suspend fun triggerScan(folder: String = ""): Result<ScanResultDto> = runCatching {
        apiService.triggerScan(ScanRequest(folder))
    }

    suspend fun getScanStatus(): Result<ScanJobDto> = runCatching {
        apiService.getScanStatus()
    }

    suspend fun getAISettings(): Result<AISettingsResponse> = runCatching {
        apiService.getAISettings()
    }

    suspend fun updateAISettings(request: UpdateAISettingsRequest): Result<AISettingsResponse> = runCatching {
        apiService.updateAISettings(request)
    }

    suspend fun testAISettings(
        provider: String,
        baseUrl: String,
        apiKey: String
    ): Result<AIProbeResultDto> = runCatching {
        apiService.testAISettings(TestAISettingsRequest(provider, baseUrl, apiKey))
    }

    suspend fun getLibrarySettings(): Result<LibrarySettingsResponse> = runCatching {
        apiService.getLibrarySettings()
    }

    suspend fun updateLibrarySettings(folder: String): Result<LibrarySettingsResponse> = runCatching {
        apiService.updateLibrarySettings(UpdateLibrarySettingsRequest(folder))
    }
}
