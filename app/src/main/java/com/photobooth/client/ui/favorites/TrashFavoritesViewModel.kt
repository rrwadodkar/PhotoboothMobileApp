package com.photobooth.client.ui.favorites

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.PhotoDto
import com.photobooth.client.data.api.dto.SpamScanSummaryDto
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.PhotoRepository
import com.photobooth.client.ui.common.PhotoSessionHolder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TrashFavoritesUiState(
    val favorites: List<PhotoDto> = emptyList(),
    val trashed: List<PhotoDto> = emptyList(),
    val spam: List<PhotoDto> = emptyList(),
    val selectedSpamIds: Set<String> = emptySet(),
    val spamSummary: SpamScanSummaryDto? = null,
    val isLoading: Boolean = false,
    val isScanningSpam: Boolean = false,
    val snackbarMessage: String? = null
)

@HiltViewModel
class TrashFavoritesViewModel @Inject constructor(
    private val photoRepository: PhotoRepository,
    private val photoSessionHolder: PhotoSessionHolder,
    val mediaUrlBuilder: MediaUrlBuilder,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(TrashFavoritesUiState())
    val uiState: StateFlow<TrashFavoritesUiState> = _uiState.asStateFlow()

    fun loadFavorites() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            photoRepository.searchPhotos(favoritesOnly = true)
                .onSuccess { list ->
                    photoSessionHolder.setPhotos(list)
                    _uiState.update { it.copy(favorites = list, isLoading = false) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun loadTrash() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            photoRepository.listTrash()
                .onSuccess { list ->
                    _uiState.update { it.copy(trashed = list, isLoading = false) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun loadSpam() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            photoRepository.listSpam()
                .onSuccess { list ->
                    photoSessionHolder.setPhotos(list)
                    _uiState.update { it.copy(spam = list, isLoading = false) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun scanSpam() {
        viewModelScope.launch {
            _uiState.update { it.copy(isScanningSpam = true) }
            photoRepository.scanSpam()
                .onSuccess { res ->
                    photoSessionHolder.setPhotos(res.photos)
                    val s = res.summary
                    val unscannedNote = if (s.unscannedFaces > 0) {
                        " • ${s.unscannedFaces} pending AI/face scan"
                    } else {
                        ""
                    }
                    _uiState.update {
                        it.copy(
                            isScanningSpam = false,
                            spam = res.photos,
                            spamSummary = s,
                            selectedSpamIds = emptySet(),
                            snackbarMessage = "Scanned ${s.scanned} photos • ${s.spamCount} spam (${s.newlyFlagged} new)$unscannedNote"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isScanningSpam = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun toggleSpamSelection(photoId: String) {
        _uiState.update { state ->
            val next = state.selectedSpamIds.toMutableSet()
            if (!next.add(photoId)) next.remove(photoId)
            state.copy(selectedSpamIds = next)
        }
    }

    fun clearSpamSelection() {
        _uiState.update { it.copy(selectedSpamIds = emptySet()) }
    }

    fun markNotSpam(photoIds: List<String>) {
        if (photoIds.isEmpty()) return
        viewModelScope.launch {
            photoRepository.markNotSpam(photoIds)
                .onSuccess {
                    val idSet = photoIds.toSet()
                    _uiState.update { state ->
                        state.copy(
                            spam = state.spam.filterNot { it.id in idSet },
                            selectedSpamIds = state.selectedSpamIds - idSet,
                            snackbarMessage = "Marked ${photoIds.size} item(s) as not spam"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun trashSpam(photoIds: List<String> = emptyList()) {
        viewModelScope.launch {
            photoRepository.trashSpam(photoIds)
                .onSuccess {
                    _uiState.update { state ->
                        if (photoIds.isEmpty()) {
                            state.copy(
                                spam = emptyList(),
                                selectedSpamIds = emptySet(),
                                snackbarMessage = "Moved all flagged spam to Trash"
                            )
                        } else {
                            val idSet = photoIds.toSet()
                            state.copy(
                                spam = state.spam.filterNot { it.id in idSet },
                                selectedSpamIds = state.selectedSpamIds - idSet,
                                snackbarMessage = "Moved ${photoIds.size} item(s) to Trash"
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun restorePhoto(photoId: String) {
        viewModelScope.launch {
            photoRepository.restorePhoto(photoId)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            trashed = state.trashed.filterNot { it.id == photoId },
                            snackbarMessage = "Photo restored"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun deletePermanently(photoId: String) {
        viewModelScope.launch {
            photoRepository.deletePhoto(photoId, permanent = true)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            trashed = state.trashed.filterNot { it.id == photoId },
                            snackbarMessage = "Permanently deleted"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            photoRepository.emptyTrash()
                .onSuccess { count ->
                    _uiState.update {
                        it.copy(trashed = emptyList(), snackbarMessage = "Emptied $count item(s)")
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun openFavoriteInViewer(photoId: String): Int {
        val current = _uiState.value.favorites
        photoSessionHolder.setPhotos(current)
        return current.indexOfFirst { it.id == photoId }.coerceAtLeast(0)
    }

    fun openSpamInViewer(photoId: String): Int {
        val current = _uiState.value.spam
        photoSessionHolder.setPhotos(current)
        return current.indexOfFirst { it.id == photoId }.coerceAtLeast(0)
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
