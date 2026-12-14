package com.photobooth.client.ui.viewer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.DetectedFaceDto
import com.photobooth.client.data.api.dto.PersonDto
import com.photobooth.client.data.api.dto.PhotoDto
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.PeopleRepository
import com.photobooth.client.data.repository.PhotoRepository
import com.photobooth.client.ui.common.PhotoSessionHolder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PhotoViewerUiState(
    val photos: List<PhotoDto> = emptyList(),
    val detectedFacesByPhoto: Map<String, List<DetectedFaceDto>> = emptyMap(),
    val people: List<PersonDto> = emptyList(),
    val showFaceOverlay: Boolean = true,
    val isRunningAutotag: Boolean = false,
    val isSavingMetadata: Boolean = false,
    val snackbarMessage: String? = null
)

@HiltViewModel
class PhotoViewerViewModel @Inject constructor(
    private val photoRepository: PhotoRepository,
    private val peopleRepository: PeopleRepository,
    private val photoSessionHolder: PhotoSessionHolder,
    val mediaUrlBuilder: MediaUrlBuilder,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(PhotoViewerUiState(photos = photoSessionHolder.photos.value))
    val uiState: StateFlow<PhotoViewerUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            photoSessionHolder.photos.collect { list ->
                _uiState.update { it.copy(photos = list) }
            }
        }
        loadPeople()
    }

    fun loadPeople() {
        viewModelScope.launch {
            peopleRepository.listPeople().onSuccess { people ->
                _uiState.update { it.copy(people = people) }
            }
        }
    }

    fun loadDetectedFaces(photoId: String) {
        viewModelScope.launch {
            photoRepository.listDetectedFaces(photoId).onSuccess { faces ->
                _uiState.update { state ->
                    state.copy(detectedFacesByPhoto = state.detectedFacesByPhoto + (photoId to faces))
                }
            }
        }
    }

    fun toggleFaceOverlay() {
        _uiState.update { it.copy(showFaceOverlay = !it.showFaceOverlay) }
    }

    fun autotagPhoto(photoId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningAutotag = true) }
            photoRepository.autotagPhoto(photoId)
                .onSuccess { res ->
                    _uiState.update {
                        it.copy(
                            isRunningAutotag = false,
                            snackbarMessage = "Found ${res.facesDetected} face(s), auto-tagged ${res.autoTagged}"
                        )
                    }
                    loadDetectedFaces(photoId)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isRunningAutotag = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun assignFaceToPerson(photoId: String, faceId: String, personId: String) {
        viewModelScope.launch {
            photoRepository.assignDetectedFace(photoId, faceId, personId)
                .onSuccess {
                    _uiState.update { it.copy(snackbarMessage = "Face tagged & enrolled") }
                    loadDetectedFaces(photoId)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun createPersonAndAssignFace(photoId: String, faceId: String, personName: String) {
        if (personName.isBlank()) return
        viewModelScope.launch {
            peopleRepository.createPerson(personName)
                .onSuccess { person ->
                    loadPeople()
                    assignFaceToPerson(photoId, faceId, person.id)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun toggleFavorite(photoId: String) {
        viewModelScope.launch {
            photoRepository.toggleFavorite(photoId)
                .onSuccess { newFav ->
                    photoSessionHolder.updateFavorite(photoId, newFav)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun saveMetadata(
        photoId: String,
        title: String,
        description: String,
        tagsCsv: String,
        place: String,
        onDone: () -> Unit
    ) {
        val tags = tagsCsv.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingMetadata = true) }
            photoRepository.updateMetadata(
                photoId = photoId,
                title = title.trim(),
                description = description.trim(),
                tags = tags,
                place = place.trim()
            )
                .onSuccess { updated ->
                    photoSessionHolder.updatePhoto(updated)
                    _uiState.update {
                        it.copy(isSavingMetadata = false, snackbarMessage = "Details saved")
                    }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isSavingMetadata = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun deletePhoto(photoId: String, permanent: Boolean = false, onRemoved: () -> Unit) {
        viewModelScope.launch {
            photoRepository.deletePhoto(photoId, permanent)
                .onSuccess {
                    photoSessionHolder.removePhoto(photoId)
                    _uiState.update {
                        it.copy(
                            snackbarMessage = if (permanent) "Permanently deleted" else "Moved to trash"
                        )
                    }
                    if (photoSessionHolder.photos.value.isEmpty()) {
                        onRemoved()
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
