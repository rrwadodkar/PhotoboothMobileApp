package com.photobooth.client.data.api.dto

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class MemoryVideoDto(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    val title: String,
    val subtitle: String = "",
    val theme: String = "warm",
    @SerialName("source_type") val sourceType: String = "",
    @SerialName("source_id") val sourceId: String = "",
    @SerialName("photo_ids") val photoIds: List<String> = emptyList(),
    @SerialName("cover_photo_id") val coverPhotoId: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double = 0.0,
    @SerialName("video_url") val videoUrl: String? = null,
    val status: String = "queued",
    @SerialName("error_message") val errorMessage: String? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = ""
)

@Serializable
data class MemorySuggestionDto(
    val key: String,
    val title: String,
    val subtitle: String = "",
    @SerialName("source_type") val sourceType: String = "",
    @SerialName("source_id") val sourceId: String = "",
    @SerialName("photo_count") val photoCount: Int = 0,
    @SerialName("cover_photo_id") val coverPhotoId: String? = null,
    @SerialName("photo_ids") val photoIds: List<String> = emptyList(),
    @SerialName("default_theme") val defaultTheme: String = "warm"
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CreateMemoryRequest(
    val title: String = "",
    val subtitle: String = "",
    val prompt: String = "",
    val theme: String = "warm",
    @SerialName("source_type") val sourceType: String = "",
    @SerialName("source_id") val sourceId: String = "",
    @SerialName("photo_ids") val photoIds: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("selection_mode") val selectionMode: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("max_photos") val maxPhotos: Int? = null,
    @SerialName("seconds_per_photo") val secondsPerPhoto: Double = 2.8
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PreviewMemoryRequest(
    @SerialName("source_type") val sourceType: String,
    @SerialName("source_id") val sourceId: String,
    @SerialName("selection_mode") val selectionMode: String = "best",
    @SerialName("max_photos") val maxPhotos: Int = 18,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val prompt: String? = null,
    val theme: String = "warm"
)

@Serializable
data class MemoryPhotoPreviewDto(
    val id: String,
    val reason: String = "",
    val score: Int = 0,
    @SerialName("is_favorite") val isFavorite: Boolean = false,
    val place: String = "",
    @SerialName("taken_at") val takenAt: String = "",
    @SerialName("is_video") val isVideo: Boolean = false
)

@Serializable
data class MemoryPreviewResponse(
    val title: String = "",
    val subtitle: String = "",
    val theme: String = "warm",
    @SerialName("selection_mode") val selectionMode: String = "best",
    @SerialName("total_candidates") val totalCandidates: Int = 0,
    @SerialName("selected_count") val selectedCount: Int = 0,
    val photos: List<MemoryPhotoPreviewDto> = emptyList()
)

@Serializable
data class AISettingsDto(
    @SerialName("user_id") val userId: String? = null,
    val provider: String = "ollama",
    @SerialName("base_url") val baseUrl: String = "",
    val model: String = "llava:7b",
    @SerialName("has_api_key") val hasApiKey: Boolean = false,
    @SerialName("fallback_providers") val fallbackProviders: List<String> = emptyList(),
    @SerialName("timeout_seconds") val timeoutSeconds: Int = 180,
    @SerialName("max_tokens") val maxTokens: Int = 256,
    @SerialName("max_tags_limit") val maxTagsLimit: Int = 25,
    @SerialName("updated_at") val updatedAt: String = ""
)

@Serializable
data class AIProviderDto(
    val id: String,
    val label: String,
    @SerialName("default_base_url") val defaultBaseUrl: String = "",
    @SerialName("default_model") val defaultModel: String = "",
    val description: String = ""
)

@Serializable
data class AISettingsResponse(
    val settings: AISettingsDto,
    val providers: List<AIProviderDto> = emptyList()
)

@Serializable
data class UpdateAISettingsRequest(
    val provider: String,
    @SerialName("base_url") val baseUrl: String,
    val model: String,
    @SerialName("api_key") val apiKey: String = "",
    @SerialName("clear_api_key") val clearApiKey: Boolean = false,
    @SerialName("fallback_providers") val fallbackProviders: List<String> = emptyList(),
    @SerialName("timeout_seconds") val timeoutSeconds: Int = 180,
    @SerialName("max_tokens") val maxTokens: Int = 256,
    @SerialName("max_tags_limit") val maxTagsLimit: Int = 25
)

@Serializable
data class TestAISettingsRequest(
    val provider: String,
    @SerialName("base_url") val baseUrl: String,
    @SerialName("api_key") val apiKey: String = ""
)

@Serializable
data class AIProbeResultDto(
    val ok: Boolean = false,
    val provider: String = "",
    @SerialName("base_url") val baseUrl: String = "",
    val models: List<String> = emptyList(),
    val error: String? = null
)

@Serializable
data class ScannerFolderOptionDto(
    val name: String,
    val path: String = "",
    @SerialName("relative_path") val relativePath: String = "",
    @SerialName("image_count") val imageCount: Int = 0
)

@Serializable
data class LibrarySettingsResponse(
    val folder: String = "",
    @SerialName("resolved_path") val resolvedPath: String = "",
    @SerialName("library_root") val libraryRoot: String = "",
    val folders: List<ScannerFolderOptionDto> = emptyList()
)

@Serializable
data class UpdateLibrarySettingsRequest(
    val folder: String
)

@Serializable
data class ScanRequest(
    val folder: String = ""
)

@Serializable
data class ScanResultDto(
    @SerialName("job_id") val jobId: String? = null,
    val status: String = "",
    val total: Int = 0,
    val seen: Int = 0,
    val indexed: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    @SerialName("already_running") val alreadyRunning: Boolean = false
)

@Serializable
data class ScanJobDto(
    val id: String? = null,
    val status: String = "idle",
    val active: Boolean = false,
    val total: Int = 0,
    val seen: Int = 0,
    val indexed: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    @SerialName("current_path") val currentPath: String = "",
    @SerialName("current_folder") val currentFolder: String = "",
    @SerialName("last_error") val lastError: String = "",
    val revision: Long = 0
)
