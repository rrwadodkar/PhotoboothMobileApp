package com.photobooth.client.ui.memories

import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.CreateMemoryRequest
import com.photobooth.client.data.api.dto.MemoryPreviewResponse
import com.photobooth.client.data.api.dto.MemoryVideoDto
import com.photobooth.client.data.api.dto.PhotoDto
import com.photobooth.client.data.api.dto.PreviewMemoryRequest
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.MemorySettingsRepository
import com.photobooth.client.data.repository.PhotoRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class ReelThemeOption(
    val id: String,
    val label: String,
    val secondsPerPhoto: Double,
    val durationLabel: String
)

object ReelDefaults {
    const val SELECTION_BEST = "best"
    const val SELECTION_FAVORITES = "favorites"
    const val SELECTION_PICK_PHOTOS = "selected"

    val THEME_OPTIONS = listOf(
        ReelThemeOption(id = "warm", label = "Warm", secondsPerPhoto = 2.8, durationLabel = "2.8s"),
        ReelThemeOption(id = "cinematic", label = "Cinematic", secondsPerPhoto = 3.2, durationLabel = "3.2s"),
        ReelThemeOption(id = "upbeat", label = "Upbeat", secondsPerPhoto = 2.0, durationLabel = "2.0s")
    )

    val CLIP_COUNTS = listOf(6, 12, 18, 24)
}

data class CreateReelSheetState(
    val sourceType: String,
    val sourceId: String,
    val sourceTitle: String,
    val title: String,
    val selectionMode: String = ReelDefaults.SELECTION_BEST,
    val prompt: String = "",
    val theme: String = "warm",
    val secondsPerPhoto: Double = 2.8,
    val maxPhotos: Int = 18,
    val availablePhotos: List<PhotoDto> = emptyList(),
    val isLoadingAvailablePhotos: Boolean = false,
    val selectedPhotoIds: Set<String> = emptySet(),
    val preview: MemoryPreviewResponse? = null,
    val isPreviewLoading: Boolean = false,
    val previewError: String? = null,
    val isSubmitting: Boolean = false
)

data class ReelSharePayload(
    val file: File,
    val title: String
)

data class ReelFeatureUiState(
    val reels: List<MemoryVideoDto> = emptyList(),
    val isLoadingReels: Boolean = false,
    val sheet: CreateReelSheetState? = null,
    val activePlaybackMemory: MemoryVideoDto? = null,
    val activeStreamUrl: String? = null,
    val isSavingReelId: String? = null,
    val isSharingReelId: String? = null,
    val sharePayload: ReelSharePayload? = null
)

/**
 * Coordinates highlight-reel curation previews, generation, 2.5s render polling,
 * Media3 playback URL preparation, and local Save / Share / Delete actions.
 */
class ReelFeatureController(
    private val scope: CoroutineScope,
    private val memoryRepository: MemorySettingsRepository,
    private val photoRepository: PhotoRepository,
    val mediaUrlBuilder: MediaUrlBuilder,
    private val errorParser: ApiErrorParser,
    private val onMessage: (String) -> Unit
) {
    private val _state = MutableStateFlow(ReelFeatureUiState())
    val state: StateFlow<ReelFeatureUiState> = _state.asStateFlow()

    private var pollingJob: Job? = null
    private var previewJob: Job? = null

    fun loadReels() {
        scope.launch {
            _state.update { it.copy(isLoadingReels = true) }
            memoryRepository.listMemories()
                .onSuccess { list ->
                    _state.update { it.copy(reels = list, isLoadingReels = false) }
                    ensurePollingIfNeeded(list)
                }
                .onFailure {
                    _state.update { it.copy(isLoadingReels = false) }
                }
        }
    }

    fun openCreateReelSheet(
        sourceType: String,
        sourceId: String,
        sourceTitle: String,
        initialPhotos: List<PhotoDto> = emptyList(),
        albumIdForPicker: String? = null
    ) {
        val defaultTitle = buildString {
            val base = sourceTitle.trim().ifBlank {
                if (sourceType == "trip") "Trip" else "Album"
            }
            append(base)
            if (!base.endsWith("Highlights", ignoreCase = true)) {
                append(" Highlights")
            }
        }
        _state.update {
            it.copy(
                sheet = CreateReelSheetState(
                    sourceType = sourceType,
                    sourceId = sourceId,
                    sourceTitle = sourceTitle,
                    title = defaultTitle,
                    availablePhotos = initialPhotos,
                    isLoadingAvailablePhotos = initialPhotos.isEmpty() && !albumIdForPicker.isNullOrBlank()
                )
            )
        }
        if (initialPhotos.isEmpty() && !albumIdForPicker.isNullOrBlank()) {
            scope.launch {
                photoRepository.listAlbumPhotos(albumIdForPicker)
                    .onSuccess { photos ->
                        _state.update { st ->
                            val sheet = st.sheet ?: return@update st
                            if (sheet.sourceType == sourceType && sheet.sourceId == sourceId) {
                                st.copy(
                                    sheet = sheet.copy(
                                        availablePhotos = photos,
                                        isLoadingAvailablePhotos = false
                                    )
                                )
                            } else {
                                st
                            }
                        }
                    }
                    .onFailure {
                        _state.update { st ->
                            val sheet = st.sheet ?: return@update st
                            st.copy(sheet = sheet.copy(isLoadingAvailablePhotos = false))
                        }
                    }
            }
        }
        schedulePreview()
    }

    fun dismissSheet() {
        previewJob?.cancel()
        _state.update { it.copy(sheet = null) }
    }

    fun updateTitle(title: String) {
        _state.update { st ->
            val sheet = st.sheet ?: return@update st
            st.copy(sheet = sheet.copy(title = title))
        }
    }

    fun updatePrompt(prompt: String) {
        _state.update { st ->
            val sheet = st.sheet ?: return@update st
            st.copy(sheet = sheet.copy(prompt = prompt))
        }
        schedulePreview()
    }

    fun updateSelectionMode(mode: String) {
        _state.update { st ->
            val sheet = st.sheet ?: return@update st
            st.copy(
                sheet = sheet.copy(
                    selectionMode = mode,
                    previewError = null
                )
            )
        }
        if (mode == ReelDefaults.SELECTION_PICK_PHOTOS) {
            previewJob?.cancel()
        } else {
            schedulePreview()
        }
    }

    fun updateTheme(option: ReelThemeOption) {
        _state.update { st ->
            val sheet = st.sheet ?: return@update st
            st.copy(
                sheet = sheet.copy(
                    theme = option.id,
                    secondsPerPhoto = option.secondsPerPhoto
                )
            )
        }
        schedulePreview()
    }

    fun updateMaxPhotos(count: Int) {
        val clamped = count.coerceIn(1, 24)
        _state.update { st ->
            val sheet = st.sheet ?: return@update st
            st.copy(sheet = sheet.copy(maxPhotos = clamped))
        }
        schedulePreview()
    }

    fun toggleSelectedPhoto(photoId: String) {
        _state.update { st ->
            val sheet = st.sheet ?: return@update st
            val updated = if (photoId in sheet.selectedPhotoIds) {
                sheet.selectedPhotoIds - photoId
            } else {
                sheet.selectedPhotoIds + photoId
            }
            st.copy(sheet = sheet.copy(selectedPhotoIds = updated))
        }
    }

    private fun schedulePreview() {
        val sheet = _state.value.sheet ?: return
        if (sheet.selectionMode == ReelDefaults.SELECTION_PICK_PHOTOS) return
        previewJob?.cancel()
        previewJob = scope.launch {
            delay(200L)
            val current = _state.value.sheet ?: return@launch
            if (current.selectionMode == ReelDefaults.SELECTION_PICK_PHOTOS) return@launch
            _state.update { st ->
                val cur = st.sheet ?: return@update st
                st.copy(sheet = cur.copy(isPreviewLoading = true, previewError = null))
            }
            memoryRepository.previewMemory(
                PreviewMemoryRequest(
                    sourceType = current.sourceType,
                    sourceId = current.sourceId,
                    selectionMode = current.selectionMode,
                    maxPhotos = current.maxPhotos,
                    prompt = current.prompt.trim().takeIf { it.isNotEmpty() },
                    theme = current.theme
                )
            )
                .onSuccess { resp ->
                    _state.update { st ->
                        val cur = st.sheet ?: return@update st
                        st.copy(
                            sheet = cur.copy(
                                preview = resp,
                                isPreviewLoading = false,
                                previewError = null
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _state.update { st ->
                        val cur = st.sheet ?: return@update st
                        st.copy(
                            sheet = cur.copy(
                                isPreviewLoading = false,
                                previewError = errorParser.messageFrom(err)
                            )
                        )
                    }
                }
        }
    }

    fun generateReel() {
        val current = _state.value.sheet ?: return
        if (current.isSubmitting) return
        val isPickMode = current.selectionMode == ReelDefaults.SELECTION_PICK_PHOTOS
        if (isPickMode && current.selectedPhotoIds.isEmpty()) {
            onMessage("Select at least 1 photo for your reel")
            return
        }
        if (!isPickMode && current.preview != null && current.preview.selectedCount == 0) {
            onMessage("No matching photos found for this selection")
            return
        }

        val request = if (isPickMode) {
            val orderedIds = current.availablePhotos
                .map { it.id }
                .filter { it in current.selectedPhotoIds }
                .ifEmpty { current.selectedPhotoIds.toList() }
            CreateMemoryRequest(
                title = current.title.trim(),
                prompt = current.prompt.trim(),
                theme = current.theme,
                sourceType = current.sourceType,
                sourceId = current.sourceId,
                photoIds = orderedIds,
                selectionMode = ReelDefaults.SELECTION_PICK_PHOTOS,
                maxPhotos = orderedIds.size.coerceIn(1, 24),
                secondsPerPhoto = current.secondsPerPhoto
            )
        } else {
            CreateMemoryRequest(
                title = current.title.trim(),
                prompt = current.prompt.trim(),
                theme = current.theme,
                sourceType = current.sourceType,
                sourceId = current.sourceId,
                selectionMode = current.selectionMode,
                maxPhotos = current.maxPhotos,
                secondsPerPhoto = current.secondsPerPhoto
            )
        }

        scope.launch {
            _state.update { st ->
                val cur = st.sheet ?: return@update st
                st.copy(sheet = cur.copy(isSubmitting = true))
            }
            memoryRepository.createMemory(request)
                .onSuccess { created ->
                    previewJob?.cancel()
                    _state.update { st ->
                        val updatedReels = listOf(created) + st.reels.filterNot { it.id == created.id }
                        st.copy(
                            reels = updatedReels,
                            sheet = null
                        )
                    }
                    onMessage("Queued '${created.title}' • rendering reel")
                    startPollingUntilCompleted()
                }
                .onFailure { err ->
                    _state.update { st ->
                        val cur = st.sheet ?: return@update st
                        st.copy(sheet = cur.copy(isSubmitting = false))
                    }
                    onMessage(errorParser.messageFrom(err))
                }
        }
    }

    fun openPlayer(memory: MemoryVideoDto) {
        if (memory.status != "completed") {
            onMessage("Reel is still ${memory.status}")
            return
        }
        scope.launch {
            memoryRepository.prepareMemoryStreamUrl(memory.id)
                .onSuccess { streamUrl ->
                    _state.update {
                        it.copy(
                            activePlaybackMemory = memory,
                            activeStreamUrl = streamUrl
                        )
                    }
                }
                .onFailure { err ->
                    onMessage(errorParser.messageFrom(err))
                }
        }
    }

    fun closePlayer() {
        _state.update { it.copy(activePlaybackMemory = null, activeStreamUrl = null) }
    }

    fun saveReel(memory: MemoryVideoDto) {
        if (_state.value.isSavingReelId == memory.id) return
        scope.launch {
            _state.update { it.copy(isSavingReelId = memory.id) }
            memoryRepository.saveReelToGallery(memory)
                .onSuccess { savedPath ->
                    _state.update { it.copy(isSavingReelId = null) }
                    onMessage("Saved to $savedPath")
                }
                .onFailure { err ->
                    _state.update { it.copy(isSavingReelId = null) }
                    onMessage(errorParser.messageFrom(err))
                }
        }
    }

    fun shareReel(memory: MemoryVideoDto) {
        if (_state.value.isSharingReelId == memory.id) return
        scope.launch {
            _state.update { it.copy(isSharingReelId = memory.id) }
            memoryRepository.downloadReelToCache(memory)
                .onSuccess { file ->
                    _state.update {
                        it.copy(
                            isSharingReelId = null,
                            sharePayload = ReelSharePayload(file = file, title = memory.title)
                        )
                    }
                }
                .onFailure { err ->
                    _state.update { it.copy(isSharingReelId = null) }
                    onMessage(errorParser.messageFrom(err))
                }
        }
    }

    fun consumeSharePayload() {
        _state.update { it.copy(sharePayload = null) }
    }

    fun deleteReel(memoryId: String) {
        scope.launch {
            memoryRepository.deleteMemory(memoryId)
                .onSuccess {
                    _state.update { st ->
                        val closingPlayer = st.activePlaybackMemory?.id == memoryId
                        st.copy(
                            reels = st.reels.filterNot { it.id == memoryId },
                            activePlaybackMemory = if (closingPlayer) null else st.activePlaybackMemory,
                            activeStreamUrl = if (closingPlayer) null else st.activeStreamUrl
                        )
                    }
                    onMessage("Reel deleted")
                }
                .onFailure { err ->
                    onMessage(errorParser.messageFrom(err))
                }
        }
    }

    private fun ensurePollingIfNeeded(list: List<MemoryVideoDto>) {
        if (hasPendingReels(list)) {
            startPollingUntilCompleted()
        }
    }

    private fun startPollingUntilCompleted() {
        if (pollingJob?.isActive == true) return
        pollingJob = scope.launch {
            while (isActive) {
                delay(2500L)
                val list = memoryRepository.listMemories().getOrNull() ?: continue
                _state.update { st ->
                    val updatedPlayback = st.activePlaybackMemory?.let { active ->
                        list.firstOrNull { it.id == active.id } ?: active
                    }
                    st.copy(reels = list, activePlaybackMemory = updatedPlayback)
                }
                if (!hasPendingReels(list)) break
            }
        }
    }

    companion object {
        fun filterReelsForSource(
            reels: List<MemoryVideoDto>,
            sourceType: String,
            sourceId: String
        ): List<MemoryVideoDto> = reels.filter {
            it.sourceType.equals(sourceType, ignoreCase = true) && it.sourceId == sourceId
        }

        fun hasPendingReels(reels: List<MemoryVideoDto>): Boolean =
            reels.any { it.status == "queued" || it.status == "rendering" }
    }
}
