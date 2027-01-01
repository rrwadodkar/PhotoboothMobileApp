package com.photobooth.client.data.repository

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.*
import com.photobooth.client.data.local.TokenStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MemorySettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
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

    suspend fun previewMemory(request: PreviewMemoryRequest): Result<MemoryPreviewResponse> = runCatching {
        apiService.previewMemory(request)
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

    suspend fun downloadReelToCache(memory: MemoryVideoDto): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = sanitizeReelFileName(memory.title, memory.id)
            val reelsDir = File(context.cacheDir, "reels").apply { mkdirs() }
            val outFile = File(reelsDir, safeName)
            streamReelVideo(memory.id) { input ->
                outFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
            outFile
        }
    }

    suspend fun saveReelToGallery(memory: MemoryVideoDto): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = sanitizeReelFileName(memory.title, memory.id)
            streamReelVideo(memory.id) { input ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val resolver = context.contentResolver
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Photobooth/Reels")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IOException("Unable to create gallery video entry")
                    try {
                        resolver.openOutputStream(uri)?.use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                        } ?: throw IOException("Unable to open gallery video output stream")
                        resolver.update(
                            uri,
                            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                            null,
                            null
                        )
                    } catch (e: Exception) {
                        resolver.delete(uri, null, null)
                        throw e
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                        "Photobooth/Reels"
                    ).apply { mkdirs() }
                    val dest = File(dir, fileName)
                    dest.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                    MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
                }
            }
            "Movies/Photobooth/Reels/$fileName"
        }
    }

    private suspend fun streamReelVideo(memoryId: String, consumer: (InputStream) -> Unit) {
        val resp = apiService.downloadMemoryVideo(memoryId)
        if (!resp.isSuccessful) {
            throw IOException("Failed to download reel (HTTP ${resp.code()})")
        }
        val body = resp.body() ?: throw IOException("Empty reel response body")
        body.use { responseBody ->
            responseBody.byteStream().use(consumer)
        }
    }

    private fun sanitizeReelFileName(title: String, memoryId: String): String {
        val stem = title
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .ifBlank { "Photobooth_Reel" }
            .take(48)
        val suffix = memoryId.take(8).ifBlank { "reel" }
        return "${stem}_$suffix.mp4"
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
