package com.photobooth.client.ui.memories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.CreateMemoryRequest
import com.photobooth.client.data.api.dto.MemorySuggestionDto
import com.photobooth.client.data.api.dto.MemoryVideoDto
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.MemorySettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MemoriesUiState(
    val memories: List<MemoryVideoDto> = emptyList(),
    val suggestions: List<MemorySuggestionDto> = emptyList(),
    val isLoading: Boolean = false,
    val isCreating: Boolean = false,
    val activePlaybackTitle: String? = null,
    val activeStreamUrl: String? = null,
    val snackbarMessage: String? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class MemoriesViewModel @Inject constructor(
    private val repository: MemorySettingsRepository,
    val mediaUrlBuilder: MediaUrlBuilder,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(MemoriesUiState())
    val uiState: StateFlow<MemoriesUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null

    init {
        loadMemories()
    }

    fun loadMemories() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            repository.listMemories()
                .onSuccess { list ->
                    _uiState.update { it.copy(memories = list, isLoading = false) }
                    ensurePollingIfNeeded(list)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = errorParser.messageFrom(err))
                    }
                }

            repository.listSuggestions().onSuccess { suggestions ->
                _uiState.update { it.copy(suggestions = suggestions) }
            }
        }
    }

    fun createFromPrompt(title: String, prompt: String, theme: String) {
        if (prompt.isBlank() && title.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCreating = true) }
            repository.createMemory(
                CreateMemoryRequest(
                    title = title.trim(),
                    prompt = prompt.trim(),
                    theme = theme
                )
            )
                .onSuccess { created ->
                    _uiState.update { state ->
                        val updated = listOf(created) + state.memories.filterNot { it.id == created.id }
                        state.copy(
                            memories = updated,
                            isCreating = false,
                            snackbarMessage = "Rendering memory reel..."
                        )
                    }
                    startPollingUntilCompleted()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isCreating = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun createFromSuggestion(suggestion: MemorySuggestionDto) {
        viewModelScope.launch {
            _uiState.update { it.copy(isCreating = true) }
            repository.createMemory(
                CreateMemoryRequest(
                    title = suggestion.title,
                    subtitle = suggestion.subtitle,
                    theme = suggestion.defaultTheme,
                    sourceType = suggestion.sourceType,
                    sourceId = suggestion.sourceId,
                    photoIds = suggestion.photoIds
                )
            )
                .onSuccess { created ->
                    _uiState.update { state ->
                        val updated = listOf(created) + state.memories.filterNot { it.id == created.id }
                        state.copy(
                            memories = updated,
                            isCreating = false,
                            snackbarMessage = "Queued '${created.title}'"
                        )
                    }
                    startPollingUntilCompleted()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isCreating = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun autoGenerateAll() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCreating = true) }
            repository.autoGenerateMemories()
                .onSuccess { createdList ->
                    _uiState.update {
                        it.copy(
                            isCreating = false,
                            snackbarMessage = "Queued ${createdList.size} memory reel(s)"
                        )
                    }
                    loadMemories()
                    startPollingUntilCompleted()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isCreating = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun deleteMemory(memoryId: String) {
        viewModelScope.launch {
            repository.deleteMemory(memoryId)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            memories = state.memories.filterNot { it.id == memoryId },
                            snackbarMessage = "Memory deleted"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun openPlayer(memory: MemoryVideoDto) {
        if (memory.status != "completed") {
            _uiState.update { it.copy(snackbarMessage = "Memory is still ${memory.status}") }
            return
        }
        viewModelScope.launch {
            repository.prepareMemoryStreamUrl(memory.id)
                .onSuccess { streamUrl ->
                    _uiState.update {
                        it.copy(
                            activePlaybackTitle = memory.title,
                            activeStreamUrl = streamUrl
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun closePlayer() {
        _uiState.update { it.copy(activePlaybackTitle = null, activeStreamUrl = null) }
    }

    private fun ensurePollingIfNeeded(list: List<MemoryVideoDto>) {
        val hasPending = list.any { it.status == "queued" || it.status == "rendering" }
        if (hasPending) {
            startPollingUntilCompleted()
        }
    }

    private fun startPollingUntilCompleted() {
        if (pollingJob?.isActive == true) return
        pollingJob = viewModelScope.launch {
            while (isActive) {
                delay(2500L)
                val result = repository.listMemories()
                val list = result.getOrNull() ?: continue
                _uiState.update { it.copy(memories = list) }
                val stillRendering = list.any { it.status == "queued" || it.status == "rendering" }
                if (!stillRendering) break
            }
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
